#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "syscall/nuxora_sdcard_guard.h"
#include "syscall/syscall.h"
#include "syscall/sysnum.h"
#include "tracee/mem.h"
#include "tracee/reg.h"
#include "path/path.h"
#include "path/binding.h"

#define NUXORA_BYPASS_EXPIRE_SEC (3L * 24L * 60L * 60L) /* 3 days = 259200s */

static void nuxora_strip_trailing_slashes(char *p)
{
	size_t len = strlen(p);
	while (len > 1 && p[len - 1] == '/') {
		p[--len] = '\0';
	}
}

static bool nuxora_has_dotdot(const char *rel)
{
	if (!rel || rel[0] == '\0')
		return false;
	if (strcmp(rel, "..") == 0)
		return true;
	if (strncmp(rel, "../", 3) == 0)
		return true;
	size_t len = strlen(rel);
	if (len >= 3 && strcmp(rel + len - 3, "/..") == 0)
		return true;
	if (strstr(rel, "/../") != NULL)
		return true;
	return false;
}

/**
 * Checks if a canonical host path lies in Android shared storage.
 * If it is a subpath inside primary storage, writes the relative path into @rel_out.
 * If it is a top-level protected directory or external /storage/XXXX path, sets @rel_out to "".
 */
static bool nuxora_classify_host_storage_path(const char *raw_host_path,
					      char *rel_out, size_t rel_size)
{
	char buf[PATH_MAX];
	if (!raw_host_path || raw_host_path[0] == '\0')
		return false;

	strncpy(buf, raw_host_path, sizeof(buf) - 1);
	buf[sizeof(buf) - 1] = '\0';
	nuxora_strip_trailing_slashes(buf);

	rel_out[0] = '\0';

	if (strcmp(buf, "/sdcard") == 0 ||
	    strcmp(buf, "/mnt/sdcard") == 0 ||
	    strcmp(buf, "/storage") == 0 ||
	    strcmp(buf, "/storage/emulated") == 0 ||
	    strcmp(buf, "/storage/emulated/0") == 0 ||
	    strcmp(buf, "/storage/self") == 0 ||
	    strcmp(buf, "/storage/self/primary") == 0 ||
	    strcmp(buf, "/data/media/0") == 0) {
		return true;
	}

	static const char *const prefixes[] = {
		"/storage/emulated/0/",
		"/storage/self/primary/",
		"/data/media/0/",
		"/mnt/sdcard/",
		"/sdcard/"
	};

	for (size_t i = 0; i < sizeof(prefixes) / sizeof(prefixes[0]); i++) {
		size_t plen = strlen(prefixes[i]);
		if (strncmp(buf, prefixes[i], plen) == 0) {
			strncpy(rel_out, buf + plen, rel_size - 1);
			rel_out[rel_size - 1] = '\0';
			return true;
		}
	}

	/* Any other path under /storage/ (e.g. external SD card /storage/XXXX-XXXX/...) */
	if (strncmp(buf, "/storage/", 9) == 0) {
		return true;
	}

	return false;
}

static bool nuxora_is_bypass_active_or_expire(const char *rootfs)
{
	char flag_path[PATH_MAX];
	char ts_path[PATH_MAX];

	if (!rootfs || rootfs[0] == '\0')
		return false;

	if (snprintf(flag_path, sizeof(flag_path), "%s/etc/.nuxora_bypass_sdcard_delete", rootfs) >= (int) sizeof(flag_path))
		return false;
	if (snprintf(ts_path, sizeof(ts_path), "%s/etc/.nuxora_bypass_last_activity", rootfs) >= (int) sizeof(ts_path))
		return false;

	if (access(flag_path, F_OK) != 0)
		return false;

	time_t now = time(NULL);
	long long last_ts = 0;

	FILE *f = fopen(ts_path, "r");
	if (f != NULL) {
		if (fscanf(f, "%lld", &last_ts) != 1)
			last_ts = 0;
		fclose(f);
	}

	if (now > 0 && last_ts > 0 && ((long long) now - last_ts) >= (long long) NUXORA_BYPASS_EXPIRE_SEC) {
		unlink(flag_path);
		unlink(ts_path);
		fprintf(stderr, "[Nuxora PRoot Security] Bypass hapus /sdcard telah KEDALUWARSA (3 hari tanpa aktivitas). Perlindungan otomatis aktif kembali!\n");
		return false;
	}

	/* Refresh last activity timestamp because user actively performed a destructive op on /sdcard */
	if (now > 0) {
		FILE *wf = fopen(ts_path, "w");
		if (wf != NULL) {
			fprintf(wf, "%lld\n", (long long) now);
			fclose(wf);
		}
	}

	return true;
}

static bool nuxora_is_whitelisted_subpath(const char *rootfs, const char *rel)
{
	char allow_path[PATH_MAX];
	char line[PATH_MAX];

	if (!rootfs || !rel || rel[0] == '\0' || nuxora_has_dotdot(rel))
		return false;

	if (snprintf(allow_path, sizeof(allow_path), "%s/etc/.nuxora_allowed_sdcard_paths", rootfs) >= (int) sizeof(allow_path))
		return false;

	FILE *f = fopen(allow_path, "r");
	if (f == NULL)
		return false;

	bool allowed = false;
	while (fgets(line, sizeof(line), f) != NULL) {
		char *s = line;
		while (*s == ' ' || *s == '\t' || *s == '/')
			s++;
		size_t len = strlen(s);
		while (len > 0 && (s[len - 1] == '\n' || s[len - 1] == '\r' ||
				   s[len - 1] == ' ' || s[len - 1] == '\t' || s[len - 1] == '/')) {
			s[--len] = '\0';
		}
		if (len == 0 || nuxora_has_dotdot(s))
			continue;

		if (strcmp(rel, s) == 0 ||
		    (strncmp(rel, s, len) == 0 && rel[len] == '/')) {
			allowed = true;
			break;
		}
	}

	fclose(f);
	return allowed;
}

static int nuxora_check_host_path(Tracee *tracee, const char *host_path)
{
	char rel[PATH_MAX];

	if (!nuxora_classify_host_storage_path(host_path, rel, sizeof(rel)))
		return 0;

	const char *rootfs = get_root(tracee);

	if (nuxora_is_bypass_active_or_expire(rootfs))
		return 0;

	if (rel[0] != '\0' && nuxora_is_whitelisted_subpath(rootfs, rel))
		return 0;

	fprintf(stderr, "[Nuxora PRoot Security] Penghapusan/modifikasi '%s' DIBLOKIR di level syscall untuk melindungi penyimpanan Android!\n", host_path);
	return -EACCES;
}

static int nuxora_check_sysarg_host_path(Tracee *tracee, Reg sysarg)
{
	char host_path[PATH_MAX];

	if (get_sysarg_path(tracee, host_path, sysarg) < 0)
		return 0;

	return nuxora_check_host_path(tracee, host_path);
}

static int nuxora_check_fd_host_path(Tracee *tracee, Reg fd_reg)
{
	int fd = (int) peek_reg(tracee, CURRENT, fd_reg);
	if (fd < 0)
		return 0;

	char proc_link[64];
	char host_path[PATH_MAX];
	if (snprintf(proc_link, sizeof(proc_link), "/proc/%d/fd/%d", (int) tracee->pid, fd) >= (int) sizeof(proc_link))
		return 0;

	ssize_t n = readlink(proc_link, host_path, sizeof(host_path) - 1);
	if (n <= 0)
		return 0;
	host_path[n] = '\0';

	static const char deleted_suffix[] = " (deleted)";
	size_t suffix_len = sizeof(deleted_suffix) - 1;
	if ((size_t) n > suffix_len && strcmp(host_path + n - suffix_len, deleted_suffix) == 0) {
		host_path[n - suffix_len] = '\0';
	}

	return nuxora_check_host_path(tracee, host_path);
}

int nuxora_guard_syscall_enter(Tracee *tracee, Sysnum sysnum)
{
	int status = 0;

	switch (sysnum) {
	case PR_unlink:
	case PR_rmdir:
	case PR_truncate:
	case PR_truncate64:
	case PR_creat:
		status = nuxora_check_sysarg_host_path(tracee, SYSARG_1);
		break;

	case PR_ftruncate:
	case PR_ftruncate64:
		status = nuxora_check_fd_host_path(tracee, SYSARG_1);
		break;

	case PR_unlinkat:
		status = nuxora_check_sysarg_host_path(tracee, SYSARG_2);
		break;

	case PR_rename:
		status = nuxora_check_sysarg_host_path(tracee, SYSARG_1);
		if (status == 0)
			status = nuxora_check_sysarg_host_path(tracee, SYSARG_2);
		break;

	case PR_renameat:
	case PR_renameat2:
		status = nuxora_check_sysarg_host_path(tracee, SYSARG_2);
		if (status == 0)
			status = nuxora_check_sysarg_host_path(tracee, SYSARG_4);
		break;

	case PR_open: {
		word_t flags = peek_reg(tracee, CURRENT, SYSARG_2);
		if ((flags & O_TRUNC) != 0)
			status = nuxora_check_sysarg_host_path(tracee, SYSARG_1);
		break;
	}

	case PR_openat:
	case PR_openat2: {
		word_t flags = peek_reg(tracee, CURRENT, SYSARG_3);
		if ((flags & O_TRUNC) != 0)
			status = nuxora_check_sysarg_host_path(tracee, SYSARG_2);
		break;
	}

	default:
		break;
	}

	return status;
}
