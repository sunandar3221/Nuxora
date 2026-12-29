package com.nuxora.app.utils;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import com.nuxora.app.NuxoraApplication;

import rikka.shizuku.Shizuku;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class ShizukuHelper {

    private static final String TAG = "ShizukuHelper";
    public static final int SHIZUKU_PERMISSION_REQUEST_CODE = 2001;
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static volatile Method sNewProcessMethod;

    public interface OperationCallback {
        void onComplete(boolean success, String message);
    }

    public static boolean isShizukuInstalledAndRunning() {
        try {
            return NuxoraApplication.isShizukuConnected() || Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasShizukuPermission() {
        if (!isShizukuInstalledAndRunning()) {
            return false;
        }
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static int getShizukuUid() {
        if (!isShizukuInstalledAndRunning()) {
            return -1;
        }
        try {
            return Shizuku.getUid();
        } catch (Throwable t) {
            return -1;
        }
    }

    public static void requestShizukuPermission() {
        try {
            if (isShizukuInstalledAndRunning()) {
                if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Method getNewProcessMethod() throws NoSuchMethodException {
        Method cached = sNewProcessMethod;
        if (cached != null) {
            return cached;
        }
        synchronized (ShizukuHelper.class) {
            cached = sNewProcessMethod;
            if (cached == null) {
                Method method = Shizuku.class.getDeclaredMethod(
                        "newProcess", String[].class, String[].class, String.class);
                method.setAccessible(true);
                sNewProcessMethod = method;
                cached = method;
            }
            return cached;
        }
    }

    /**
     * Executes an argv command directly via Shizuku ADB / root context.
     */
    public static Process execProcess(String[] cmd, String workingDir) throws Exception {
        if (cmd == null || cmd.length == 0) {
            throw new IllegalArgumentException("Command array must not be empty");
        }
        Method method = getNewProcessMethod();
        String dir = (workingDir != null && !workingDir.isEmpty()) ? workingDir : null;
        return (Process) method.invoke(null, cmd, null, dir);
    }

    /**
     * Executes shell command via Shizuku ADB / root context.
     */
    public static Process execCommand(String cmd) throws Exception {
        return execProcess(new String[]{"/system/bin/sh", "-c", cmd}, null);
    }

    /**
     * Lists direct subdirectories inside hostPath using Shizuku privileges.
     * Returns null if Shizuku permission is missing or the command fails/times out.
     */
    public static List<String> listSubdirectoriesViaShizuku(String hostPath) {
        if (!hasShizukuPermission() || hostPath == null || hostPath.isEmpty()) {
            return null;
        }
        Process process = null;
        try {
            process = execProcess(new String[]{
                    "/system/bin/sh", "-c",
                    "cd \"$1\" 2>/dev/null || exit 1; for d in */ ; do [ -d \"$d\" ] && printf '%s\\n' \"${d%/}\"; done",
                    "_", hostPath
            }, null);
            if (process == null) {
                return null;
            }
            try {
                process.getOutputStream().close();
            } catch (Exception ignored) {}

            final List<String> dirs = new ArrayList<>();
            final Process procRef = process;
            Thread outThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(procRef.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String name = line.trim();
                        if (!name.isEmpty() && !".".equals(name) && !"..".equals(name)) {
                            dirs.add(name);
                        }
                    }
                } catch (Exception ignored) {}
            }, "Nuxora-Shizuku-ListOut");
            outThread.setDaemon(true);
            outThread.start();

            Thread errThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(procRef.getErrorStream(), StandardCharsets.UTF_8))) {
                    while (reader.readLine() != null) {
                        // Drain stderr to prevent pipe blocking
                    }
                } catch (Exception ignored) {}
            }, "Nuxora-Shizuku-ListErr");
            errThread.setDaemon(true);
            errThread.start();

            boolean finished = waitForProcess(process, 5000L);
            if (!finished) {
                destroyProcess(process);
                return null;
            }
            outThread.join(1000L);
            errThread.join(500L);

            if (process.exitValue() != 0) {
                return null;
            }
            Collections.sort(dirs, String::compareToIgnoreCase);
            return dirs;
        } catch (Throwable t) {
            Log.e(TAG, "listSubdirectoriesViaShizuku error: " + t.getMessage());
            if (process != null) {
                destroyProcess(process);
            }
            return null;
        }
    }

    private static boolean waitForProcess(Process process, long timeoutMs) throws InterruptedException {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            return process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        }
        final boolean[] done = {false};
        Thread waiter = new Thread(() -> {
            try {
                process.waitFor();
                done[0] = true;
            } catch (InterruptedException ignored) {}
        }, "Nuxora-Shizuku-Wait");
        waiter.setDaemon(true);
        waiter.start();
        waiter.join(timeoutMs);
        return done[0] && !waiter.isAlive();
    }

    private static void destroyProcess(Process process) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                process.destroyForcibly();
            } else {
                process.destroy();
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Executes shell command via Shizuku and captures stdout
     */
    public static String execCommandWithOutput(String cmd) {
        try {
            Process process = execCommand(cmd);
            if (process == null) return "";
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }
            waitForProcess(process, 5000L);
            return output.toString().trim();
        } catch (Exception e) {
            Log.e(TAG, "execCommandWithOutput error: " + e.getMessage());
            return "";
        }
    }

    /**
     * Grant MANAGE_EXTERNAL_STORAGE, lift Scoped Storage isolation, and ensure Shizuku Bridge is running.
     */
    public static void grantStoragePermissionsViaShizukuAsync(Context context, OperationCallback callback) {
        EXECUTOR.execute(() -> {
            boolean success = grantStoragePermissionsViaShizuku(context);
            if (callback != null) {
                callback.onComplete(success, success ?
                        "Izin penyimpanan dan Shizuku Bridge aktif untuk akses Android/data & Android/obb!" :
                        "Gagal menerapkan izin via Shizuku.");
            }
        });
    }

    /**
     * Grant MANAGE_EXTERNAL_STORAGE, apply available AppOps, and start ShizukuBridgeServer.
     */
    public static boolean grantStoragePermissionsViaShizuku(Context context) {
        if (!hasShizukuPermission()) {
            return false;
        }
        try {
            ShizukuBridgeServer.getInstance().ensureStarted();
        } catch (Throwable t) {
            Log.e(TAG, "Failed to start ShizukuBridgeServer", t);
        }

        String pkg = context.getPackageName();
        int uid = getShizukuUid();
        try {
            List<String> commandList = new ArrayList<>();
            // 1. Grant system permissions
            commandList.add("pm grant " + pkg + " android.permission.READ_EXTERNAL_STORAGE");
            commandList.add("pm grant " + pkg + " android.permission.WRITE_EXTERNAL_STORAGE");
            commandList.add("pm grant " + pkg + " android.permission.MANAGE_EXTERNAL_STORAGE");

            // 2. Grant AppOps for All Files Access
            commandList.add("appops set " + pkg + " MANAGE_EXTERNAL_STORAGE allow");
            commandList.add("appops set " + pkg + " android:manage_external_storage allow");
            commandList.add("cmd appops set " + pkg + " MANAGE_EXTERNAL_STORAGE allow");

            // 3. Lift Scoped Storage isolation flags where supported (Android 11-12)
            commandList.add("appops set " + pkg + " NO_ISOLATED_STORAGE allow");
            commandList.add("appops set " + pkg + " android:no_isolated_storage allow");
            commandList.add("cmd appops set " + pkg + " android:no_isolated_storage allow");
            commandList.add("appops set " + pkg + " LEGACY_STORAGE allow");
            commandList.add("appops set " + pkg + " android:legacy_storage allow");
            commandList.add("cmd appops set " + pkg + " android:legacy_storage allow");
            commandList.add("appops set " + pkg + " ACCESS_RESTRICTED_PERMISSIONS allow");
            commandList.add("cmd appops set " + pkg + " ACCESS_RESTRICTED_PERMISSIONS allow");

            // 4. Only run direct /data/media chmod when Shizuku runs as Root (UID 0);
            //    under ADB shell (UID 2000), /data/media/0 is blocked by media_rw ownership.
            if (uid == 0) {
                commandList.add("chmod -R 777 /data/media/0/Android/data 2>/dev/null || true");
                commandList.add("chmod -R 777 /data/media/0/Android/obb 2>/dev/null || true");
                commandList.add("chmod 755 /data/data/" + pkg + " 2>/dev/null || true");
            }

            for (String cmd : commandList) {
                Process process = null;
                try {
                    String safeCmd = cmd.contains(">/dev/null") ? cmd : (cmd + " >/dev/null 2>&1");
                    process = execCommand(safeCmd);
                    if (process != null) {
                        boolean done = waitForProcess(process, 5000L);
                        if (!done) {
                            destroyProcess(process);
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Command failed: " + cmd + " (" + e.getMessage() + ")");
                    if (process != null) {
                        destroyProcess(process);
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "grantStoragePermissionsViaShizuku error", t);
            return false;
        }
    }
}
