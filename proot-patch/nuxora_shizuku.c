#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#define NXSZ_VERSION_STR "nuxora-shizuku 1.7.2\n"
#define NXSZ_PROTO_VERSION 1

/*
 * Android Bionic static startup (bionic_elf_tls.cpp) requires PT_TLS alignment
 * >= 64 on ARM64 and >= 32 on ARM32 with skew 0 (p_vaddr % p_align == 0).
 * Linking statically against NDK libc.a alone yields p_align=8, causing SIGABRT.
 */
__asm__(
    ".section .tdata.nuxora_align,\"awT\",%progbits\n"
    ".balign 64\n"
    ".byte 1\n"
    ".zero 63\n"
    ".previous\n"
);

#define MODE_EXEC 1
#define MODE_TEST_DIR 2
#define MODE_READ_FILE 3
#define MODE_WRITE_FILE 4
#define MODE_PING 5

#define FRAME_STDIN  'I'
#define FRAME_STDOUT 'O'
#define FRAME_STDERR 'E'
#define FRAME_EXIT   'X'

#define IO_BUF_SIZE 16384
#define MAX_ARGC 1024
#define MAX_ARG_LEN (1024u * 1024u)

static int write_all(int fd, const void *buf, size_t len)
{
    const uint8_t *p = (const uint8_t *)buf;
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = write(fd, p + sent, len - sent);
        if (n < 0) {
            if (errno == EINTR)
                continue;
            return -1;
        }
        if (n == 0)
            return -1;
        sent += (size_t)n;
    }
    return 0;
}

static int read_exact(int fd, void *buf, size_t len)
{
    uint8_t *p = (uint8_t *)buf;
    size_t got = 0;
    while (got < len) {
        ssize_t n = read(fd, p + got, len - got);
        if (n < 0) {
            if (errno == EINTR)
                continue;
            return -1;
        }
        if (n == 0)
            return -1;
        got += (size_t)n;
    }
    return 0;
}

static void put_be16(uint8_t *b, uint16_t v)
{
    b[0] = (uint8_t)((v >> 8) & 0xFFu);
    b[1] = (uint8_t)(v & 0xFFu);
}

static void put_be32(uint8_t *b, uint32_t v)
{
    b[0] = (uint8_t)((v >> 24) & 0xFFu);
    b[1] = (uint8_t)((v >> 16) & 0xFFu);
    b[2] = (uint8_t)((v >> 8) & 0xFFu);
    b[3] = (uint8_t)(v & 0xFFu);
}

static uint32_t get_be32(const uint8_t *b)
{
    return ((uint32_t)b[0] << 24) |
           ((uint32_t)b[1] << 16) |
           ((uint32_t)b[2] << 8)  |
           ((uint32_t)b[3]);
}

static int send_frame(int fd, uint8_t type, const void *data, uint32_t len)
{
    uint8_t hdr[5];
    hdr[0] = type;
    put_be32(hdr + 1, len);
    if (write_all(fd, hdr, sizeof(hdr)) < 0)
        return -1;
    if (len > 0 && write_all(fd, data, (size_t)len) < 0)
        return -1;
    return 0;
}

static int connect_bridge(uint16_t port)
{
    int fd = socket(AF_INET, SOCK_STREAM, 0);
    if (fd < 0)
        return -1;

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons(port);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    while (connect(fd, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
        if (errno == EINTR)
            continue;
        close(fd);
        return -1;
    }
    return fd;
}

static int drain_payload_to_fd(int sock_fd, uint32_t len, int out_fd)
{
    uint8_t buf[IO_BUF_SIZE];
    uint32_t rem = len;
    while (rem > 0) {
        size_t chunk = rem < sizeof(buf) ? (size_t)rem : sizeof(buf);
        if (read_exact(sock_fd, buf, chunk) < 0)
            return -1;
        if (out_fd >= 0) {
            if (write_all(out_fd, buf, chunk) < 0) {
                if (errno == EPIPE)
                    return -2;
                return -1;
            }
        }
        rem -= (uint32_t)chunk;
    }
    return 0;
}

static int parse_port(const char *s, uint16_t *out)
{
    if (!s || s[0] == '\0')
        return -1;
    char *end = NULL;
    errno = 0;
    long val = strtol(s, &end, 10);
    if (errno != 0 || end == s || *end != '\0' || val < 1 || val > 65535)
        return -1;
    *out = (uint16_t)val;
    return 0;
}

static void print_usage(void)
{
    const char *msg =
        "Usage: nuxora-shizuku [--version] [--no-stdin] [--quiet-unauth] [-w <cwd>]\n"
        "                      (ping | test-dir <path> | read <path> | write <path> | exec [--] <cmd> [args...])\n";
    (void)write_all(STDERR_FILENO, msg, strlen(msg));
}

int main(int argc, char **argv)
{
    int no_stdin = 0;
    int quiet_unauth = 0;
    const char *cwd = "";
    int i = 1;

    (void)signal(SIGPIPE, SIG_IGN);

    while (i < argc) {
        if (strcmp(argv[i], "--version") == 0) {
            (void)write_all(STDOUT_FILENO, NXSZ_VERSION_STR, strlen(NXSZ_VERSION_STR));
            return 0;
        } else if (strcmp(argv[i], "--no-stdin") == 0) {
            no_stdin = 1;
            i++;
        } else if (strcmp(argv[i], "--quiet-unauth") == 0) {
            quiet_unauth = 1;
            i++;
        } else if (strcmp(argv[i], "-w") == 0) {
            if (i + 1 >= argc) {
                print_usage();
                return 2;
            }
            cwd = argv[i + 1];
            i += 2;
        } else if (strcmp(argv[i], "--") == 0) {
            i++;
            break;
        } else if (argv[i][0] == '-') {
            print_usage();
            return 2;
        } else {
            break;
        }
    }

    if (i >= argc) {
        print_usage();
        return 2;
    }

    const char *subcmd = argv[i++];
    uint8_t mode = 0;
    int forward_stdin = 0;

    if (strcmp(subcmd, "ping") == 0) {
        mode = MODE_PING;
    } else if (strcmp(subcmd, "test-dir") == 0) {
        mode = MODE_TEST_DIR;
        if (i >= argc) {
            print_usage();
            return 2;
        }
    } else if (strcmp(subcmd, "read") == 0) {
        mode = MODE_READ_FILE;
        if (i >= argc) {
            print_usage();
            return 2;
        }
    } else if (strcmp(subcmd, "write") == 0) {
        mode = MODE_WRITE_FILE;
        forward_stdin = !no_stdin;
        if (i >= argc) {
            print_usage();
            return 2;
        }
    } else if (strcmp(subcmd, "exec") == 0) {
        mode = MODE_EXEC;
        forward_stdin = !no_stdin;
        if (i < argc && strcmp(argv[i], "--") == 0) {
            i++;
        }
        if (i >= argc) {
            print_usage();
            return 2;
        }
    } else {
        print_usage();
        return 2;
    }

    int cmd_argc = argc - i;
    if (cmd_argc < 0 || cmd_argc > MAX_ARGC) {
        const char *msg = "nuxora-shizuku: too many arguments\n";
        (void)write_all(STDERR_FILENO, msg, strlen(msg));
        return 2;
    }

    const char *port_env = getenv("NUXORA_SHIZUKU_PORT");
    const char *token_env = getenv("NUXORA_SHIZUKU_TOKEN");
    uint16_t port = 0;
    if (parse_port(port_env, &port) < 0 || !token_env || token_env[0] == '\0') {
        if (!quiet_unauth) {
            const char *msg = "nuxora-shizuku: Shizuku bridge environment is not active\n";
            (void)write_all(STDERR_FILENO, msg, strlen(msg));
        }
        return 125;
    }

    size_t token_len = strlen(token_env);
    size_t cwd_len = strlen(cwd);
    if (token_len > 256 || cwd_len > 16384) {
        const char *msg = "nuxora-shizuku: invalid token or cwd length\n";
        (void)write_all(STDERR_FILENO, msg, strlen(msg));
        return 2;
    }

    int sock_fd = connect_bridge(port);
    if (sock_fd < 0) {
        if (!quiet_unauth) {
            const char *msg = "nuxora-shizuku: unable to connect to Shizuku bridge\n";
            (void)write_all(STDERR_FILENO, msg, strlen(msg));
        }
        return 125;
    }

    uint8_t hdr[12];
    hdr[0] = 'N';
    hdr[1] = 'X';
    hdr[2] = 'S';
    hdr[3] = 'Z';
    hdr[4] = NXSZ_PROTO_VERSION;
    hdr[5] = mode;
    put_be16(hdr + 6, (uint16_t)token_len);
    put_be16(hdr + 8, (uint16_t)cwd_len);
    put_be16(hdr + 10, (uint16_t)cmd_argc);

    if (write_all(sock_fd, hdr, sizeof(hdr)) < 0 ||
        write_all(sock_fd, token_env, token_len) < 0 ||
        (cwd_len > 0 && write_all(sock_fd, cwd, cwd_len) < 0)) {
        close(sock_fd);
        if (!quiet_unauth) {
            const char *msg = "nuxora-shizuku: failed to send request header\n";
            (void)write_all(STDERR_FILENO, msg, strlen(msg));
        }
        return 125;
    }

    for (int a = 0; a < cmd_argc; a++) {
        size_t alen = strlen(argv[i + a]);
        if (alen > MAX_ARG_LEN) {
            close(sock_fd);
            const char *msg = "nuxora-shizuku: argument too large\n";
            (void)write_all(STDERR_FILENO, msg, strlen(msg));
            return 2;
        }
        uint8_t lbuf[4];
        put_be32(lbuf, (uint32_t)alen);
        if (write_all(sock_fd, lbuf, sizeof(lbuf)) < 0 ||
            (alen > 0 && write_all(sock_fd, argv[i + a], alen) < 0)) {
            close(sock_fd);
            return 125;
        }
    }

    int stdin_open = forward_stdin ? 1 : 0;
    if (!stdin_open) {
        if (send_frame(sock_fd, FRAME_STDIN, NULL, 0) < 0) {
            close(sock_fd);
            return 125;
        }
    }

    uint8_t in_buf[IO_BUF_SIZE];
    int exit_code = 125;

    for (;;) {
        struct pollfd pfds[2];
        nfds_t nfds = 1;
        pfds[0].fd = sock_fd;
        pfds[0].events = POLLIN;
        pfds[0].revents = 0;

        if (stdin_open) {
            pfds[1].fd = STDIN_FILENO;
            pfds[1].events = POLLIN;
            pfds[1].revents = 0;
            nfds = 2;
        }

        int pr = poll(pfds, nfds, -1);
        if (pr < 0) {
            if (errno == EINTR)
                continue;
            exit_code = 125;
            break;
        }

        if (stdin_open && (pfds[1].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL))) {
            if (pfds[1].revents & (POLLIN | POLLHUP)) {
                ssize_t nr;
                do {
                    nr = read(STDIN_FILENO, in_buf, sizeof(in_buf));
                } while (nr < 0 && errno == EINTR);

                if (nr > 0) {
                    if (send_frame(sock_fd, FRAME_STDIN, in_buf, (uint32_t)nr) < 0) {
                        stdin_open = 0;
                    }
                } else {
                    stdin_open = 0;
                    (void)send_frame(sock_fd, FRAME_STDIN, NULL, 0);
                }
            } else {
                stdin_open = 0;
                (void)send_frame(sock_fd, FRAME_STDIN, NULL, 0);
            }
        }

        if (pfds[0].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL)) {
            uint8_t fhdr[5];
            if (read_exact(sock_fd, fhdr, sizeof(fhdr)) < 0) {
                break;
            }
            uint8_t ftype = fhdr[0];
            uint32_t flen = get_be32(fhdr + 1);

            if (ftype == FRAME_STDOUT || ftype == FRAME_STDERR) {
                int target_fd = (ftype == FRAME_STDOUT) ? STDOUT_FILENO : STDERR_FILENO;
                int dr = drain_payload_to_fd(sock_fd, flen, target_fd);
                if (dr == -2) {
                    close(sock_fd);
                    return 141;
                }
                if (dr < 0) {
                    break;
                }
            } else if (ftype == FRAME_EXIT) {
                if (flen == 4) {
                    uint8_t cbuf[4];
                    if (read_exact(sock_fd, cbuf, 4) == 0) {
                        uint32_t raw_code = get_be32(cbuf);
                        exit_code = (int)(raw_code & 0xFFu);
                    }
                }
                break;
            } else {
                break;
            }
        }
    }

    close(sock_fd);
    return exit_code;
}
