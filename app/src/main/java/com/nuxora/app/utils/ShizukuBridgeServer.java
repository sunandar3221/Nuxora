package com.nuxora.app.utils;

import android.os.Build;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Authenticated loopback TCP bridge allowing PRoot Linux processes to run
 * Shizuku-privileged operations (UID 2000 ADB shell / UID 0 root) with
 * binary-safe streaming stdin/stdout/stderr.
 */
public class ShizukuBridgeServer {

    private static final String TAG = "ShizukuBridgeServer";

    private static final byte[] MAGIC = new byte[]{'N', 'X', 'S', 'Z'};
    private static final byte PROTOCOL_VERSION = 1;

    private static final byte MODE_EXEC = 1;
    private static final byte MODE_TEST_DIR = 2;
    private static final byte MODE_READ_FILE = 3;
    private static final byte MODE_WRITE_FILE = 4;
    private static final byte MODE_PING = 5;

    private static final byte FRAME_STDIN = 'I';
    private static final byte FRAME_STDOUT = 'O';
    private static final byte FRAME_STDERR = 'E';
    private static final byte FRAME_EXIT = 'X';

    private static final int MAX_ARGC = 1024;
    private static final int MAX_ARG_LEN = 1024 * 1024;
    private static final int MAX_FRAME_LEN = 1024 * 1024;
    private static final int IO_BUFFER_SIZE = 16384;

    private static final ShizukuBridgeServer INSTANCE = new ShizukuBridgeServer();

    private ServerSocket serverSocket;
    private int port = -1;
    private String token = "";
    private byte[] tokenBytes = new byte[0];
    private volatile boolean running = false;
    private ExecutorService clientExecutor;

    private ShizukuBridgeServer() {}

    public static ShizukuBridgeServer getInstance() {
        return INSTANCE;
    }

    public synchronized void ensureStarted() throws IOException {
        if (running && serverSocket != null && !serverSocket.isClosed() && port > 0 && !token.isEmpty()) {
            return;
        }

        SecureRandom random = new SecureRandom();
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : raw) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        token = sb.toString();
        tokenBytes = token.getBytes(StandardCharsets.UTF_8);

        InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        serverSocket = new ServerSocket(0, 32, loopback);
        port = serverSocket.getLocalPort();
        running = true;

        clientExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "Nuxora-ShizukuBridge-Client");
            t.setDaemon(true);
            return t;
        });

        final ServerSocket socketRef = serverSocket;
        Thread acceptThread = new Thread(() -> acceptLoop(socketRef), "Nuxora-ShizukuBridge-Accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        Log.i(TAG, "ShizukuBridgeServer listening on 127.0.0.1:" + port);
    }

    public int getPort() {
        return port;
    }

    public String getToken() {
        return token;
    }

    private void acceptLoop(ServerSocket listener) {
        while (running && !listener.isClosed()) {
            try {
                Socket client = listener.accept();
                client.setTcpNoDelay(true);
                ExecutorService exec = clientExecutor;
                if (exec != null && !exec.isShutdown()) {
                    exec.execute(() -> handleClient(client));
                } else {
                    client.close();
                }
            } catch (IOException e) {
                if (!running || listener.isClosed()) {
                    break;
                }
                Log.w(TAG, "Accept error: " + e.getMessage());
            }
        }
    }

    private void handleClient(Socket socket) {
        Process process = null;
        final Object writeLock = new Object();
        final AtomicBoolean clientBroken = new AtomicBoolean(false);

        try (Socket s = socket;
             DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), IO_BUFFER_SIZE));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), IO_BUFFER_SIZE))) {

            byte[] magicBuf = new byte[4];
            in.readFully(magicBuf);
            if (magicBuf[0] != MAGIC[0] || magicBuf[1] != MAGIC[1]
                    || magicBuf[2] != MAGIC[2] || magicBuf[3] != MAGIC[3]) {
                sendExit(out, writeLock, 124);
                return;
            }

            byte version = in.readByte();
            if (version != PROTOCOL_VERSION) {
                sendExit(out, writeLock, 124);
                return;
            }

            byte mode = in.readByte();

            int reqTokenLen = in.readUnsignedShort();
            int cwdLen = in.readUnsignedShort();
            int argc = in.readUnsignedShort();

            if (reqTokenLen == 0 || reqTokenLen > 256) {
                sendExit(out, writeLock, 124);
                return;
            }
            if (cwdLen > 16384 || argc > MAX_ARGC) {
                sendExit(out, writeLock, 2);
                return;
            }

            byte[] reqToken = new byte[reqTokenLen];
            in.readFully(reqToken);
            if (!MessageDigest.isEqual(tokenBytes, reqToken)) {
                sendExit(out, writeLock, 124);
                return;
            }

            String cwd = null;
            if (cwdLen > 0) {
                byte[] cwdBuf = new byte[cwdLen];
                in.readFully(cwdBuf);
                cwd = new String(cwdBuf, StandardCharsets.UTF_8);
            }
            String[] args = new String[argc];
            for (int i = 0; i < argc; i++) {
                int argLen = in.readInt();
                if (argLen < 0 || argLen > MAX_ARG_LEN) {
                    sendExit(out, writeLock, 2);
                    return;
                }
                byte[] argBuf = new byte[argLen];
                if (argLen > 0) {
                    in.readFully(argBuf);
                }
                args[i] = new String(argBuf, StandardCharsets.UTF_8);
            }

            if (!ShizukuHelper.hasShizukuPermission()) {
                sendExit(out, writeLock, 125);
                return;
            }

            if (mode == MODE_PING) {
                int uid = ShizukuHelper.getShizukuUid();
                byte[] msg = ("uid=" + uid + "\n").getBytes(StandardCharsets.UTF_8);
                sendFrame(out, writeLock, FRAME_STDOUT, msg, msg.length);
                sendExit(out, writeLock, 0);
                return;
            }

            String[] cmd;
            boolean forwardStdin = false;

            if (mode == MODE_TEST_DIR) {
                if (args.length < 1) {
                    sendExit(out, writeLock, 2);
                    return;
                }
                cmd = new String[]{"/system/bin/sh", "-c", "cd \"$1\" 2>/dev/null", "_", args[0]};
            } else if (mode == MODE_READ_FILE) {
                if (args.length < 1) {
                    sendExit(out, writeLock, 2);
                    return;
                }
                cmd = new String[]{"/system/bin/sh", "-c", "exec cat < \"$1\"", "_", args[0]};
            } else if (mode == MODE_WRITE_FILE) {
                if (args.length < 1) {
                    sendExit(out, writeLock, 2);
                    return;
                }
                cmd = new String[]{"/system/bin/sh", "-c", "exec cat > \"$1\"", "_", args[0]};
                forwardStdin = true;
            } else if (mode == MODE_EXEC) {
                if (args.length < 1) {
                    sendExit(out, writeLock, 2);
                    return;
                }
                if (cwd != null && !cwd.isEmpty()) {
                    cmd = new String[args.length + 5];
                    cmd[0] = "/system/bin/sh";
                    cmd[1] = "-c";
                    cmd[2] = "export PATH=\"/system/bin:/system/xbin:/vendor/bin:/sbin:$PATH\"; cd \"$1\" 2>/dev/null || exit 1; shift; exec \"$@\"";
                    cmd[3] = "_";
                    cmd[4] = cwd;
                    System.arraycopy(args, 0, cmd, 5, args.length);
                } else {
                    cmd = new String[args.length + 4];
                    cmd[0] = "/system/bin/sh";
                    cmd[1] = "-c";
                    cmd[2] = "export PATH=\"/system/bin:/system/xbin:/vendor/bin:/sbin:$PATH\"; exec \"$@\"";
                    cmd[3] = "_";
                    System.arraycopy(args, 0, cmd, 4, args.length);
                }
                forwardStdin = true;
            } else {
                sendExit(out, writeLock, 2);
                return;
            }

            try {
                process = ShizukuHelper.execProcess(cmd, null);
            } catch (Throwable t) {
                String errMsg = "nuxora-shizuku: " + (t.getMessage() != null ? t.getMessage() : t.toString()) + "\n";
                byte[] errBytes = errMsg.getBytes(StandardCharsets.UTF_8);
                safeSendFrame(out, writeLock, clientBroken, FRAME_STDERR, errBytes, errBytes.length);
                safeSendExit(out, writeLock, clientBroken, 127);
                return;
            }

            if (process == null) {
                sendExit(out, writeLock, 125);
                return;
            }

            final Process procRef = process;
            final OutputStream procIn = procRef.getOutputStream();

            if (!forwardStdin) {
                try {
                    procIn.close();
                } catch (IOException ignored) {}
            }

            Thread stdoutThread = startStreamPump(
                    procRef.getInputStream(), out, writeLock, clientBroken, FRAME_STDOUT, procRef, "Nuxora-Shizuku-Out");
            Thread stderrThread = startStreamPump(
                    procRef.getErrorStream(), out, writeLock, clientBroken, FRAME_STDERR, procRef, "Nuxora-Shizuku-Err");

            if (forwardStdin) {
                Thread stdinThread = new Thread(() -> pumpStdin(in, procIn, clientBroken, procRef), "Nuxora-Shizuku-In");
                stdinThread.setDaemon(true);
                stdinThread.start();
            }

            int exitCode = procRef.waitFor();
            stdoutThread.join(3000L);
            stderrThread.join(3000L);

            if (!clientBroken.get()) {
                safeSendExit(out, writeLock, clientBroken, exitCode);
            }
        } catch (EOFException ignored) {
            // Client disconnected cleanly before finishing header
        } catch (Throwable t) {
            Log.w(TAG, "Bridge client error: " + t.getMessage());
        } finally {
            if (process != null) {
                destroyQuietly(process);
            }
        }
    }

    private Thread startStreamPump(InputStream src,
                                   DataOutputStream out,
                                   Object writeLock,
                                   AtomicBoolean clientBroken,
                                   byte frameType,
                                   Process procRef,
                                   String threadName) {
        Thread thread = new Thread(() -> {
            byte[] buf = new byte[IO_BUFFER_SIZE];
            try {
                int n;
                while (!clientBroken.get() && (n = src.read(buf)) != -1) {
                    if (n > 0) {
                        sendFrame(out, writeLock, frameType, buf, n);
                    }
                }
            } catch (IOException e) {
                if (clientBroken.compareAndSet(false, true)) {
                    destroyQuietly(procRef);
                }
            } finally {
                try {
                    src.close();
                } catch (IOException ignored) {}
            }
        }, threadName);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void pumpStdin(DataInputStream in,
                           OutputStream procIn,
                           AtomicBoolean clientBroken,
                           Process procRef) {
        byte[] buf = new byte[IO_BUFFER_SIZE];
        try {
            while (!clientBroken.get()) {
                byte type = in.readByte();
                int len = in.readInt();
                if (type != FRAME_STDIN || len < 0 || len > MAX_FRAME_LEN) {
                    break;
                }
                if (len == 0) {
                    break;
                }
                int remaining = len;
                while (remaining > 0) {
                    int chunk = Math.min(remaining, buf.length);
                    in.readFully(buf, 0, chunk);
                    try {
                        procIn.write(buf, 0, chunk);
                    } catch (IOException writeErr) {
                        // Process closed stdin early; keep draining frame or stop cleanly
                        return;
                    }
                    remaining -= chunk;
                }
                try {
                    procIn.flush();
                } catch (IOException ignored) {
                    return;
                }
            }
        } catch (IOException e) {
            if (!clientBroken.get()) {
                // Socket closed unexpectedly by client
                clientBroken.set(true);
                destroyQuietly(procRef);
            }
        } finally {
            try {
                procIn.close();
            } catch (IOException ignored) {}
        }
    }

    private static void sendFrame(DataOutputStream out, Object lock, byte type, byte[] data, int len) throws IOException {
        synchronized (lock) {
            out.writeByte(type);
            out.writeInt(len);
            if (len > 0) {
                out.write(data, 0, len);
            }
            out.flush();
        }
    }

    private static void safeSendFrame(DataOutputStream out,
                                      Object lock,
                                      AtomicBoolean clientBroken,
                                      byte type,
                                      byte[] data,
                                      int len) {
        try {
            sendFrame(out, lock, type, data, len);
        } catch (IOException e) {
            clientBroken.set(true);
        }
    }

    private static void sendExit(DataOutputStream out, Object lock, int exitCode) throws IOException {
        synchronized (lock) {
            out.writeByte(FRAME_EXIT);
            out.writeInt(4);
            out.writeInt(exitCode);
            out.flush();
        }
    }

    private static void safeSendExit(DataOutputStream out, Object lock, AtomicBoolean clientBroken, int exitCode) {
        try {
            sendExit(out, lock, exitCode);
        } catch (IOException e) {
            clientBroken.set(true);
        }
    }

    private static void destroyQuietly(Process process) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                process.destroyForcibly();
            } else {
                process.destroy();
            }
        } catch (Throwable ignored) {}
    }
}
