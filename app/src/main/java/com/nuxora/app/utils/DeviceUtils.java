package com.nuxora.app.utils;

import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class DeviceUtils {

    /**
     * Get normalized architecture string (aarch64, armhf, x86_64, x86)
     */
    public static String getNormalizedArch() {
        String[] supportedAbis = Build.SUPPORTED_ABIS;
        if (supportedAbis != null && supportedAbis.length > 0) {
            String primary = supportedAbis[0].toLowerCase(Locale.ROOT);
            if (primary.contains("arm64") || primary.contains("aarch64")) {
                return "aarch64";
            } else if (primary.contains("arm")) {
                return "armhf";
            } else if (primary.contains("x86_64") || primary.contains("amd64")) {
                return "x86_64";
            } else if (primary.contains("x86") || primary.contains("i686") || primary.contains("i386")) {
                return "i686";
            }
        }
        return "aarch64"; // Default fallback
    }

    /**
     * Check if root access (su binary) is available on this Android device
     */
    public static boolean isRootAvailable() {
        String[] paths = {
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/system/sd/xbin/su",
            "/system/bin/failsafe/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/data/local/su",
            "/su/bin/su"
        };

        for (String path : paths) {
            if (new File(path).exists()) {
                return testSuExecution();
            }
        }
        return testSuExecution();
    }

    private static boolean testSuExecution() {
        Process process = null;
        try {
            process = Runtime.getRuntime().exec(new String[]{"su", "-c", "id"});
            final Process procRef = process;
            final StringBuilder outputBuilder = new StringBuilder();

            Thread readerThread = new Thread(() -> {
                try (InputStream in = procRef.getInputStream()) {
                    byte[] buffer = new byte[128];
                    int read;
                    int total = 0;
                    while (total < 1024 && (read = in.read(buffer)) != -1) {
                        outputBuilder.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                        total += read;
                        if (outputBuilder.toString().contains("uid=0")) {
                            break;
                        }
                    }
                } catch (Exception ignored) {}
            });
            readerThread.setDaemon(true);
            readerThread.start();

            boolean finished;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                finished = process.waitFor(5, TimeUnit.SECONDS);
            } else {
                final boolean[] done = {false};
                Thread waiter = new Thread(() -> {
                    try {
                        procRef.waitFor();
                        done[0] = true;
                    } catch (InterruptedException ignored) {}
                });
                waiter.setDaemon(true);
                waiter.start();
                waiter.join(5000);
                finished = done[0];
            }

            if (!finished) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    process.destroyForcibly();
                } else {
                    process.destroy();
                }
                return false;
            }

            readerThread.join(500);
            String output = outputBuilder.toString();
            if (!output.isEmpty()) {
                return output.contains("uid=0");
            }
            return process.exitValue() == 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (process != null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        process.destroyForcibly();
                    } else {
                        process.destroy();
                    }
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * Format byte count into human-readable string (MB, GB)
     */
    public static String formatFileSize(long bytes) {
        if (bytes <= 0) return "0 B";
        final String[] units = new String[]{"B", "KB", "MB", "GB", "TB"};
        int digitGroups = (int) (Math.log10(bytes) / Math.log10(1024));
        if (digitGroups >= units.length) digitGroups = units.length - 1;
        return String.format(Locale.US, "%.1f %s", bytes / Math.pow(1024, digitGroups), units[digitGroups]);
    }

    /**
     * API 21+ check whether a path is a symbolic link using Os.lstat (avoids java.nio.file on API 24-25).
     */
    public static boolean isSymbolicLink(File file) {
        if (file == null) return false;
        try {
            StructStat st = Os.lstat(file.getAbsolutePath());
            return OsConstants.S_ISLNK(st.st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * API 21+ readlink helper. Returns null on failure.
     */
    public static String readSymbolicLink(File file) {
        if (file == null) return null;
        try {
            return Os.readlink(file.getAbsolutePath());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * API 21+ symbolic link creator. Creates parent directories and replaces any existing entry.
     */
    public static void createSymbolicLink(File link, String target) throws IOException {
        if (link == null || target == null) {
            throw new IOException("Invalid symlink arguments");
        }
        File parent = link.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (link.exists() || isSymbolicLink(link)) {
            link.delete();
        }
        try {
            Os.symlink(target, link.getAbsolutePath());
        } catch (ErrnoException e) {
            throw new IOException("Failed to create symlink " + link.getAbsolutePath() + " -> " + target + ": " + e.getMessage(), e);
        }
    }

    /**
     * API 21+ hard link creator.
     */
    public static void createHardLink(File link, File target) throws IOException {
        if (link == null || target == null) {
            throw new IOException("Invalid hardlink arguments");
        }
        try {
            Os.link(target.getAbsolutePath(), link.getAbsolutePath());
        } catch (ErrnoException e) {
            throw new IOException("Failed to create hard link " + link.getAbsolutePath() + " -> " + target.getAbsolutePath() + ": " + e.getMessage(), e);
        }
    }

    /**
     * API 21+ read entire file as UTF-8 string.
     */
    public static String readFileUtf8(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = fis.read(buffer)) != -1) {
                baos.write(buffer, 0, read);
            }
            return baos.toString("UTF-8");
        }
    }

    /**
     * API 21+ write UTF-8 string to file, creating parent directories if needed.
     */
    public static void writeFileUtf8(File file, String content) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write((content != null ? content : "").getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Copy a regular file preserving readable and executable flags.
     */
    public static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buffer = new byte[32768];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        if (src.canExecute()) {
            dst.setExecutable(true, false);
        }
        if (src.canRead()) {
            dst.setReadable(true, false);
        }
    }

    /**
     * Recursively delete a file or directory without following symbolic links
     * (protects /root/sdcard -> /sdcard from deleting Android storage).
     */
    public static void deleteRecursive(File fileOrDirectory) {
        if (fileOrDirectory == null) return;
        if (isSymbolicLink(fileOrDirectory)) {
            fileOrDirectory.delete();
            return;
        }
        if (fileOrDirectory.isDirectory()) {
            File[] files = fileOrDirectory.listFiles();
            if (files != null) {
                for (File child : files) {
                    deleteRecursive(child);
                }
            }
        }
        fileOrDirectory.delete();
    }

    /**
     * Calculate directory size recursively without following symbolic links
     */
    public static long getDirectorySize(File dir) {
        if (dir == null || !dir.exists()) return 0;
        if (isSymbolicLink(dir)) return 0;
        if (!dir.isDirectory()) return dir.length();
        long size = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (isSymbolicLink(file)) continue;
                if (file.isDirectory()) {
                    size += getDirectorySize(file);
                } else {
                    size += file.length();
                }
            }
        }
        return size;
    }
}
