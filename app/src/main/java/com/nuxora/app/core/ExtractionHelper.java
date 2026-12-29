package com.nuxora.app.core;

import com.nuxora.app.utils.DeviceUtils;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public class ExtractionHelper {

    public interface ProgressListener {
        void onProgress(String currentFile, int count);
    }

    private static String normalizeAbsolutePath(String path) {
        Deque<String> stack = new ArrayDeque<>();
        String[] parts = path.split("/");
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                if (!stack.isEmpty()) {
                    stack.removeLast();
                }
            } else {
                stack.addLast(part);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (String segment : stack) {
            sb.append('/').append(segment);
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    private static boolean isPathInsideDir(File destDir, File candidate) throws IOException {
        String canonicalDest = normalizeAbsolutePath(destDir.getCanonicalPath());
        String rawCandidate = candidate.getPath();
        String normalizedCandidate;
        if (rawCandidate.startsWith("/")) {
            normalizedCandidate = normalizeAbsolutePath(rawCandidate);
        } else {
            normalizedCandidate = normalizeAbsolutePath(canonicalDest + "/" + rawCandidate);
        }
        return normalizedCandidate.equals(canonicalDest)
                || normalizedCandidate.startsWith(canonicalDest + "/");
    }

    private static String buildRelativePath(File fromDir, File toFile) {
        String fromNorm = normalizeAbsolutePath(fromDir.getAbsolutePath());
        String toNorm = normalizeAbsolutePath(toFile.getAbsolutePath());
        String[] fromParts = fromNorm.equals("/") ? new String[0] : fromNorm.substring(1).split("/");
        String[] toParts = toNorm.equals("/") ? new String[0] : toNorm.substring(1).split("/");

        int common = 0;
        int minLen = Math.min(fromParts.length, toParts.length);
        while (common < minLen && fromParts[common].equals(toParts[common])) {
            common++;
        }

        List<String> relParts = new ArrayList<>();
        for (int i = common; i < fromParts.length; i++) {
            relParts.add("..");
        }
        for (int i = common; i < toParts.length; i++) {
            relParts.add(toParts[i]);
        }
        if (relParts.isEmpty()) {
            return ".";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < relParts.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(relParts.get(i));
        }
        return sb.toString();
    }

    /**
     * Extract rootfs archive with automatic format detection via magic bytes.
     * Supports .tar.xz, .tar.gz, .tar.bz2, and uncompressed .tar without relying on file extension.
     */
    public static void extractArchive(File archiveFile, File destinationDir, ProgressListener listener) throws Exception {
        if (!destinationDir.exists()) {
            destinationDir.mkdirs();
        }

        if (!archiveFile.exists() || archiveFile.length() < 512) {
            throw new Exception("Berkas arsip tidak ditemukan atau terlalu kecil (" + archiveFile.length() + " bytes).");
        }

        // Read magic header bytes to determine compression format accurately
        byte[] magic = new byte[8];
        try (InputStream testIn = new FileInputStream(archiveFile)) {
            int read = testIn.read(magic);
            if (read < 2) {
                throw new Exception("Berkas arsip tidak dapat dibaca.");
            }
        }

        // Check if server returned an HTML error or text page instead of an archive
        if (magic[0] == '<' || (magic[0] == '{' && magic[1] == '"')) {
            byte[] errBuf = new byte[512];
            try (InputStream testIn = new FileInputStream(archiveFile)) {
                int read = testIn.read(errBuf);
                String errStr = new String(errBuf, 0, Math.max(0, read));
                throw new Exception("Server mengembalikan halaman web / teks error, bukan berkas sistem: " + errStr.trim());
            }
        }

        InputStream fileInputStream = new BufferedInputStream(new FileInputStream(archiveFile));
        InputStream compressorStream;
        try {
            // GZIP: 0x1F, 0x8B
            if (magic[0] == 0x1F && (magic[1] & 0xFF) == 0x8B) {
                compressorStream = new GzipCompressorInputStream(fileInputStream, true);
            }
            // XZ: 0xFD, '7', 'z', 'X', 'Z', 0x00
            else if ((magic[0] & 0xFF) == 0xFD && magic[1] == 0x37 && magic[2] == 0x7A && magic[3] == 0x58 && magic[4] == 0x5A && magic[5] == 0x00) {
                compressorStream = new XZCompressorInputStream(fileInputStream);
            }
            // BZIP2: 'B', 'Z', 'h'
            else if (magic[0] == 'B' && magic[1] == 'Z' && magic[2] == 'h') {
                compressorStream = new BZip2CompressorInputStream(fileInputStream);
            }
            // Fallback: Check file extension or treat as uncompressed tar
            else {
                String fileName = archiveFile.getName().toLowerCase();
                if (fileName.endsWith(".tar.gz") || fileName.endsWith(".tgz")) {
                    compressorStream = new GzipCompressorInputStream(fileInputStream, true);
                } else if (fileName.endsWith(".tar.xz") || fileName.endsWith(".txz")) {
                    compressorStream = new XZCompressorInputStream(fileInputStream);
                } else if (fileName.endsWith(".tar.bz2") || fileName.endsWith(".tbz2")) {
                    compressorStream = new BZip2CompressorInputStream(fileInputStream);
                } else {
                    compressorStream = fileInputStream;
                }
            }
        } catch (Exception e) {
            try {
                fileInputStream.close();
            } catch (IOException ignored) {}
            throw e;
        }

        File canonicalDestDir = new File(destinationDir.getCanonicalPath());

        try (TarArchiveInputStream tarInput = new TarArchiveInputStream(compressorStream)) {
            TarArchiveEntry entry;
            byte[] buffer = new byte[32768];
            int count = 0;

            while ((entry = tarInput.getNextEntry()) != null) {
                count++;
                if (listener != null && count % 50 == 0) {
                    listener.onProgress(entry.getName(), count);
                }

                File outputFile = new File(canonicalDestDir, entry.getName());

                // Prevent zip-slip vulnerability lexically without following rootfs symlinks
                if (!isPathInsideDir(canonicalDestDir, outputFile)) {
                    continue;
                }

                if (entry.isDirectory()) {
                    if (!outputFile.exists()) {
                        outputFile.mkdirs();
                    }
                } else if (entry.isBlockDevice() || entry.isCharacterDevice() || entry.isFIFO()
                        || entry.getName().startsWith("dev/") || entry.getName().startsWith("./dev/")) {
                    // Skip device nodes and FIFOs: unprivileged Android cannot mknod (causes 'Operation not permitted'),
                    // and PRoot already bind-mounts the host /dev and random devices anyway.
                    continue;
                } else if (entry.isSymbolicLink()) {
                    try {
                        File parent = outputFile.getParentFile();
                        if (parent != null && !parent.exists()) {
                            parent.mkdirs();
                        }
                        if (outputFile.exists() || DeviceUtils.isSymbolicLink(outputFile)) {
                            outputFile.delete();
                        }
                        DeviceUtils.createSymbolicLink(outputFile, entry.getLinkName());
                    } catch (Exception ignored) {}
                } else if (entry.isLink()) {
                    // Hard link in tar archive
                    try {
                        File targetFile = new File(canonicalDestDir, entry.getLinkName());
                        if (!isPathInsideDir(canonicalDestDir, targetFile)) {
                            continue;
                        }
                        File parent = outputFile.getParentFile();
                        if (parent != null && !parent.exists()) {
                            parent.mkdirs();
                        }
                        if (outputFile.exists() || DeviceUtils.isSymbolicLink(outputFile)) {
                            outputFile.setWritable(true);
                            outputFile.delete();
                        }
                        try {
                            DeviceUtils.createHardLink(outputFile, targetFile);
                        } catch (Throwable linkErr) {
                            if (targetFile.exists() && !DeviceUtils.isSymbolicLink(targetFile)) {
                                DeviceUtils.copyFile(targetFile, outputFile);
                            } else {
                                String relTarget = buildRelativePath(
                                        parent != null ? parent : canonicalDestDir,
                                        targetFile
                                );
                                DeviceUtils.createSymbolicLink(outputFile, relTarget);
                            }
                        }
                    } catch (Exception ignored) {}
                } else {
                    File parent = outputFile.getParentFile();
                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    if (outputFile.exists() || DeviceUtils.isSymbolicLink(outputFile)) {
                        outputFile.setWritable(true);
                        outputFile.delete();
                    }

                    try (OutputStream out = new FileOutputStream(outputFile)) {
                        int read;
                        while ((read = tarInput.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    } catch (Exception ignored) {
                        // Ignore files that unprivileged Android filesystem refuses to create
                    }

                    // Restore executable / readable permissions
                    try {
                        int mode = entry.getMode();
                        if ((mode & 0111) != 0) {
                            outputFile.setExecutable(true, false);
                        }
                        if ((mode & 0444) != 0) {
                            outputFile.setReadable(true, false);
                        }
                    } catch (Exception ignored) {}
                }
            }
        }
    }
}
