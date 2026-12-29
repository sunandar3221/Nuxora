package com.nuxora.app.core;

import com.nuxora.app.data.model.InstalledDistro;
import com.nuxora.app.utils.DeviceUtils;
import com.nuxora.app.utils.ShizukuBridgeServer;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class ScriptGenerator {

    private static String shellSingleQuote(String s) {
        return "'" + (s == null ? "" : s.replace("'", "'\"'\"'")) + "'";
    }

    private static String sanitizeUsername(String u) {
        if (u == null) return "root";
        String cleaned = u.trim().replaceAll("[^a-zA-Z0-9_.-]", "");
        return cleaned.isEmpty() ? "root" : cleaned;
    }

    /**
     * Fix DNS in rootfs /etc/resolv.conf
     */
    public static void setupDns(File rootfsDir) {
        File etcDir = new File(rootfsDir, "etc");
        if (!etcDir.exists()) {
            etcDir.mkdirs();
        }
        File resolvConf = new File(etcDir, "resolv.conf");
        try {
            if (resolvConf.exists()) {
                resolvConf.delete();
            }
            String dnsContent = "nameserver 8.8.8.8\nnameserver 1.1.1.1\nnameserver 8.8.4.4\n";
            try (FileOutputStream fos = new FileOutputStream(resolvConf)) {
                fos.write(dnsContent.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {}
    }

    /**
     * Fix common package manager issues in Android PRoot environments
     * (dpkg unsafe-io, apt sandbox user root, policy-rc.d exit 101, Android AID_INET group)
     */
    public static void setupPackageManagerFixes(File rootfsDir) {
        setupDns(rootfsDir);

        File hostsFile = new File(rootfsDir, "etc/hosts");
        if (!hostsFile.exists() || hostsFile.length() == 0) {
            try (FileOutputStream fos = new FileOutputStream(hostsFile)) {
                fos.write("127.0.0.1 localhost\n::1 localhost\n".getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {}
        }

        try {
            // 0. Ensure .l2s and tmp directories exist for link2symlink hardlink emulation
            File l2sDir = new File(rootfsDir, ".l2s");
            if (!l2sDir.exists()) {
                l2sDir.mkdirs();
            }
            File tmpDir = new File(rootfsDir, "tmp");
            if (!tmpDir.exists()) {
                tmpDir.mkdirs();
            }
            File emptySelinux = new File(rootfsDir, "tmp/.empty_selinux");
            if (!emptySelinux.exists()) {
                emptySelinux.mkdirs();
            }

            // 1. DPKG unsafe-io to prevent fsync/sync and hardlink failures on Android storage
            File dpkgConfDir = new File(rootfsDir, "etc/dpkg/dpkg.cfg.d");
            if (!dpkgConfDir.exists()) {
                dpkgConfDir.mkdirs();
            }
            File unsafeIo = new File(dpkgConfDir, "01unsafe-io");
            String dpkgConf = "force-unsafe-io\n" +
                    "force-bad-path\n" +
                    "no-debsig\n" +
                    "path-exclude=/usr/share/man/*\n" +
                    "path-exclude=/usr/share/doc/*\n" +
                    "path-include=/usr/share/doc/*/copyright\n";
            try (FileOutputStream fos = new FileOutputStream(unsafeIo)) {
                fos.write(dpkgConf.getBytes(StandardCharsets.UTF_8));
            }

            // 2. APT sandbox and dpkg option fixes for Android PRoot
            File aptConfDir = new File(rootfsDir, "etc/apt/apt.conf.d");
            if (!aptConfDir.exists()) {
                aptConfDir.mkdirs();
            }
            File aptSandbox = new File(aptConfDir, "01sandbox");
            String aptConf = "APT::Sandbox::User \"root\";\n" +
                    "APT::Sandbox::Seccomp \"false\";\n" +
                    "Dir::Cache::pkgcache \"\";\n" +
                    "Dir::Cache::srcpkgcache \"\";\n" +
                    "Acquire::http::Pipeline-Depth \"0\";\n" +
                    "Acquire::http::No-Cache \"true\";\n" +
                    "Acquire::BrokenProxy \"true\";\n" +
                    "DPkg::Options {\n" +
                    "   \"--force-unsafe-io\";\n" +
                    "   \"--force-bad-path\";\n" +
                    "   \"--no-debsig\";\n" +
                    "};\n";
            try (FileOutputStream fos = new FileOutputStream(aptSandbox)) {
                fos.write(aptConf.getBytes(StandardCharsets.UTF_8));
            }

            // 3. /usr/sbin/policy-rc.d to prevent service startup failures during dpkg configure
            File sbinDir = new File(rootfsDir, "usr/sbin");
            if (!sbinDir.exists()) {
                sbinDir.mkdirs();
            }
            File policyRc = new File(sbinDir, "policy-rc.d");
            String policyContent = "#!/bin/sh\nexit 101\n";
            try (FileOutputStream fos = new FileOutputStream(policyRc)) {
                fos.write(policyContent.getBytes(StandardCharsets.UTF_8));
            }
            policyRc.setExecutable(true, false);

            // 4. Ensure Android AID_INET (3003) exists in /etc/group
            File groupFile = new File(rootfsDir, "etc/group");
            if (groupFile.exists()) {
                boolean hasAidInet = false;
                StringBuilder groupContent = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(groupFile), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains(":3003:")) {
                            hasAidInet = true;
                        }
                        groupContent.append(line).append("\n");
                    }
                }
                if (!hasAidInet) {
                    groupContent.append("aid_inet:x:3003:root,_apt\n");
                    groupContent.append("aid_net_raw:x:3004:root\n");
                    groupContent.append("aid_admin:x:3005:root\n");
                    try (FileOutputStream fos = new FileOutputStream(groupFile)) {
                        fos.write(groupContent.toString().getBytes(StandardCharsets.UTF_8));
                    }
                }
            }

            // 5. Clean stale dpkg locks if any
            File dpkgLock = new File(rootfsDir, "var/lib/dpkg/lock");
            if (dpkgLock.exists()) dpkgLock.delete();
            File dpkgLockFrontend = new File(rootfsDir, "var/lib/dpkg/lock-frontend");
            if (dpkgLockFrontend.exists()) dpkgLockFrontend.delete();
            File aptListsLock = new File(rootfsDir, "var/lib/apt/lists/lock");
            if (aptListsLock.exists()) aptListsLock.delete();
            File aptArchiveLock = new File(rootfsDir, "var/cache/apt/archives/lock");
            if (aptArchiveLock.exists()) aptArchiveLock.delete();

            // 6. Arch Linux pacman gpg-agent fix for PRoot
            File pacmanGpgDir = new File(rootfsDir, "etc/pacman.d/gnupg");
            if (!pacmanGpgDir.exists()) {
                pacmanGpgDir.mkdirs();
            }
            File gpgAgentConf = new File(pacmanGpgDir, "gpg-agent.conf");
            if (!gpgAgentConf.exists()) {
                try (FileOutputStream fos = new FileOutputStream(gpgAgentConf)) {
                    fos.write("disable-scdaemon\n".getBytes(StandardCharsets.UTF_8));
                }
            }

            // 7. Disable pam_loginuid in /etc/pam.d/ to prevent su/sudo loginuid failures on Android kernels
            File pamDir = new File(rootfsDir, "etc/pam.d");
            if (pamDir.exists() && pamDir.isDirectory()) {
                File[] pamFiles = pamDir.listFiles();
                if (pamFiles != null) {
                    for (File f : pamFiles) {
                        if (f.isFile()) {
                            try {
                                String content = DeviceUtils.readFileUtf8(f);
                                if (content.contains("pam_loginuid.so") && !content.contains("# session required pam_loginuid.so")) {
                                    content = content.replace("session required pam_loginuid.so", "# session required pam_loginuid.so")
                                                     .replace("session\trequired\tpam_loginuid.so", "# session\trequired\tpam_loginuid.so");
                                    DeviceUtils.writeFileUtf8(f, content);
                                }
                            } catch (Exception ignored) {}
                        }
                    }
                }
            }

        } catch (Exception ignored) {}
    }

    /**
     * Installs a sudo wrapper to bypass PRoot /etc/sudoers UID ownership and SUID limitations
     */
    public static void setupSudoWrapper(File rootfsDir) {
        try {
            File binDir = new File(rootfsDir, "usr/local/bin");
            if (!binDir.exists()) binDir.mkdirs();

            File sudoWrapper = new File(binDir, "sudo");
            String content = "#!/bin/sh\n" +
                    "# Nuxora PRoot Sudo Wrapper\n" +
                    "# Allows non-root users to execute administrative commands seamlessly without SUID/PAM errors\n" +
                    "\n" +
                    "while [ $# -gt 0 ]; do\n" +
                    "    case \"$1\" in\n" +
                    "        -u|-g)\n" +
                    "            shift 2\n" +
                    "            ;;\n" +
                    "        -E|-i|-s|-H|-P|-b|-n|-v|-k|-K)\n" +
                    "            shift\n" +
                    "            ;;\n" +
                    "        --)\n" +
                    "            shift\n" +
                    "            break\n" +
                    "            ;;\n" +
                    "        -*)\n" +
                    "            shift\n" +
                    "            ;;\n" +
                    "        *)\n" +
                    "            break\n" +
                    "            ;;\n" +
                    "    esac\n" +
                    "done\n" +
                    "\n" +
                    "if [ $# -eq 0 ]; then\n" +
                    "    exec \"${SHELL:-/bin/sh}\" -l\n" +
                    "fi\n" +
                    "\n" +
                    "exec \"$@\"\n";

            try (FileOutputStream fos = new FileOutputStream(sudoWrapper)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {}
            sudoWrapper.setExecutable(true, false);

            // Also safeguard /usr/bin/sudo if it exists
            File usrBinSudo = new File(rootfsDir, "usr/bin/sudo");
            File usrBinSudoReal = new File(rootfsDir, "usr/bin/sudo.real");
            if (usrBinSudo.exists() && !DeviceUtils.isSymbolicLink(usrBinSudo) && !usrBinSudoReal.exists()) {
                usrBinSudo.renameTo(usrBinSudoReal);
                try (FileOutputStream fos = new FileOutputStream(usrBinSudo)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
                usrBinSudo.setExecutable(true, false);
            }
        } catch (Exception ignored) {}
    }

    private static void writeFile(File file, String content) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(file)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private static boolean isNuxoraWrapperFile(File file) {
        if (file == null || !file.exists() || !file.isFile() || file.length() > 16384) {
            return false;
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String l1 = reader.readLine();
            String l2 = reader.readLine();
            return l1 != null && l1.startsWith("#!/bin/sh") && l2 != null && l2.contains("Nuxora Protected");
        } catch (Exception ignored) {
            return false;
        }
    }

    public static final long BYPASS_EXPIRE_MILLIS = 3L * 24L * 60L * 60L * 1000L; // 3 days

    public static void setSdcardDeleteBypass(File rootfsDir, boolean enabled) {
        setSdcardDeleteBypass(rootfsDir, enabled, System.currentTimeMillis());
    }

    public static void setSdcardDeleteBypass(File rootfsDir, boolean enabled, long lastActivityMillis) {
        try {
            File etcDir = new File(rootfsDir, "etc");
            if (!etcDir.exists()) etcDir.mkdirs();
            File flagFile = new File(etcDir, ".nuxora_bypass_sdcard_delete");
            File tsFile = new File(etcDir, ".nuxora_bypass_last_activity");
            if (enabled) {
                writeFile(flagFile, "1\n");
                long epochSec = (lastActivityMillis > 0 ? lastActivityMillis : System.currentTimeMillis()) / 1000L;
                writeFile(tsFile, epochSec + "\n");
            } else {
                if (flagFile.exists()) flagFile.delete();
                if (tsFile.exists()) tsFile.delete();
            }
        } catch (Exception ignored) {}
    }

    /**
     * Checks if bypass has expired (no /sdcard deletion activity for >= 3 days),
     * syncs latest activity timestamp from Linux rootfs to DB, and auto-disables bypass if expired.
     * Returns true if bypass was expired and automatically disabled.
     */
    public static boolean syncAndExpireSdcardBypass(android.content.Context context, InstalledDistro distro) {
        if (distro == null || !distro.isBypassSdcardProtection()) {
            return false;
        }
        try {
            File rootfsDir = new File(distro.getRootfsPath());
            File flagFile = new File(rootfsDir, "etc/.nuxora_bypass_sdcard_delete");
            File tsFile = new File(rootfsDir, "etc/.nuxora_bypass_last_activity");
            long now = System.currentTimeMillis();

            // If Linux wrapper already expired and removed the flag file, sync DB to OFF
            if (!flagFile.exists() && distro.getBypassLastActivityAt() > 0 && (now - distro.getBypassLastActivityAt()) >= BYPASS_EXPIRE_MILLIS) {
                distro.setBypassSdcardProtection(false);
                distro.setBypassLastActivityAt(0L);
                com.nuxora.app.data.database.DistroDatabaseHelper.getInstance(context)
                        .updateBypassSdcardProtection(distro.getId(), false, 0L);
                if (tsFile.exists()) tsFile.delete();
                return true;
            }

            long fileTsMillis = 0L;
            if (tsFile.exists()) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(tsFile), StandardCharsets.UTF_8))) {
                    String line = br.readLine();
                    if (line != null && !line.trim().isEmpty()) {
                        long sec = Long.parseLong(line.trim());
                        if (sec > 0) fileTsMillis = sec * 1000L;
                    }
                } catch (Exception ignored) {}
            }

            long effectiveLast = Math.max(distro.getBypassLastActivityAt(), fileTsMillis);
            if (effectiveLast <= 0L) {
                effectiveLast = now;
                distro.setBypassLastActivityAt(effectiveLast);
                com.nuxora.app.data.database.DistroDatabaseHelper.getInstance(context)
                        .updateBypassLastActivityAt(distro.getId(), effectiveLast);
                setSdcardDeleteBypass(rootfsDir, true, effectiveLast);
                return false;
            }

            // Sync newer timestamp from Linux back into DB
            if (fileTsMillis > distro.getBypassLastActivityAt()) {
                distro.setBypassLastActivityAt(fileTsMillis);
                com.nuxora.app.data.database.DistroDatabaseHelper.getInstance(context)
                        .updateBypassLastActivityAt(distro.getId(), fileTsMillis);
            }

            if ((now - effectiveLast) >= BYPASS_EXPIRE_MILLIS) {
                distro.setBypassSdcardProtection(false);
                distro.setBypassLastActivityAt(0L);
                com.nuxora.app.data.database.DistroDatabaseHelper.getInstance(context)
                        .updateBypassSdcardProtection(distro.getId(), false, 0L);
                setSdcardDeleteBypass(rootfsDir, false, 0L);
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static void setAllowedSdcardFolders(File rootfsDir, String allowedFoldersNewlineSeparated) {
        try {
            File etcDir = new File(rootfsDir, "etc");
            if (!etcDir.exists()) etcDir.mkdirs();
            File allowFile = new File(etcDir, ".nuxora_allowed_sdcard_paths");
            if (allowedFoldersNewlineSeparated == null || allowedFoldersNewlineSeparated.trim().isEmpty()) {
                if (allowFile.exists()) {
                    allowFile.delete();
                }
                return;
            }
            StringBuilder cleaned = new StringBuilder();
            String[] lines = allowedFoldersNewlineSeparated.split("\\r?\\n");
            for (String raw : lines) {
                String norm = normalizeAllowedSdcardRelativePath(raw);
                if (!norm.isEmpty()) {
                    cleaned.append(norm).append("\n");
                }
            }
            if (cleaned.length() == 0) {
                if (allowFile.exists()) allowFile.delete();
            } else {
                writeFile(allowFile, cleaned.toString());
            }
        } catch (Exception ignored) {}
    }

    public static String normalizeAllowedSdcardRelativePath(String raw) {
        if (raw == null) return "";
        String p = raw.trim().replace("\\", "/");
        if (p.startsWith("/storage/emulated/0/")) p = p.substring("/storage/emulated/0/".length());
        else if (p.startsWith("/mnt/sdcard/")) p = p.substring("/mnt/sdcard/".length());
        else if (p.startsWith("/sdcard/")) p = p.substring("/sdcard/".length());
        else if (p.startsWith("sdcard/")) p = p.substring("sdcard/".length());
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        // Prevent empty or traversal tricks
        if (p.isEmpty() || p.equals(".") || p.equals("..") || p.contains("/../") || p.startsWith("../") || p.endsWith("/..")) {
            return "";
        }
        return p;
    }

    private static void setupBinaryWrapper(File rootfsDir, String binaryName, String wrapperContent) {
        try {
            File usrLocalBin = new File(rootfsDir, "usr/local/bin");
            if (!usrLocalBin.exists()) usrLocalBin.mkdirs();

            // Hidden internal directory for real binaries (outside PATH so users/scripts can't call rm.real directly)
            File hiddenBinDir = new File(rootfsDir, "usr/lib/.nuxora_bin");
            if (!hiddenBinDir.exists()) hiddenBinDir.mkdirs();
            File hiddenReal = new File(hiddenBinDir, binaryName);
            if (hiddenReal.exists() && isNuxoraWrapperFile(hiddenReal)) {
                hiddenReal.delete();
            }

            File localWrapper = new File(usrLocalBin, binaryName);
            writeFile(localWrapper, wrapperContent);
            localWrapper.setExecutable(true, false);

            File[] targets = new File[]{
                new File(rootfsDir, "bin/" + binaryName),
                new File(rootfsDir, "usr/bin/" + binaryName)
            };

            for (File target : targets) {
                File legacyReal = new File(target.getParentFile(), binaryName + ".real");
                if (legacyReal.exists()) {
                    if (isNuxoraWrapperFile(legacyReal)) {
                        legacyReal.delete();
                    } else if (!hiddenReal.exists()) {
                        legacyReal.renameTo(hiddenReal);
                        hiddenReal.setExecutable(true, false);
                    } else {
                        legacyReal.delete();
                    }
                }

                if (!target.exists() && !DeviceUtils.isSymbolicLink(target)) {
                    continue;
                }

                if (DeviceUtils.isSymbolicLink(target)) {
                    try {
                        String linkTarget = DeviceUtils.readSymbolicLink(target);
                        File resolvedFile = null;
                        if (linkTarget != null && !linkTarget.isEmpty()) {
                            if (linkTarget.startsWith("/")) {
                                resolvedFile = new File(rootfsDir, linkTarget.substring(1));
                            } else {
                                resolvedFile = new File(target.getParentFile(), linkTarget);
                            }
                        }
                        if (resolvedFile != null && resolvedFile.getName().equals(binaryName)
                                && resolvedFile.getCanonicalPath().startsWith(rootfsDir.getCanonicalPath() + File.separator)) {
                            if (!hiddenReal.exists() && !isNuxoraWrapperFile(resolvedFile)) {
                                resolvedFile.renameTo(hiddenReal);
                                hiddenReal.setExecutable(true, false);
                            }
                            writeFile(resolvedFile, wrapperContent);
                            resolvedFile.setExecutable(true, false);
                        } else {
                            target.delete();
                            writeFile(target, wrapperContent);
                            target.setExecutable(true, false);
                        }
                    } catch (Exception e) {
                        try {
                            target.delete();
                            writeFile(target, wrapperContent);
                            target.setExecutable(true, false);
                        } catch (Exception ignored) {}
                    }
                } else {
                    if (isNuxoraWrapperFile(target)) {
                        writeFile(target, wrapperContent);
                        target.setExecutable(true, false);
                    } else {
                        if (!hiddenReal.exists()) {
                            target.renameTo(hiddenReal);
                            hiddenReal.setExecutable(true, false);
                        } else {
                            target.delete();
                        }
                        writeFile(target, wrapperContent);
                        target.setExecutable(true, false);
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private static String getWrapperCommonHelpers() {
        return "is_nuxora_wrapper() {\n" +
                "    [ -f \"$1\" ] || return 1\n" +
                "    _l1=\"\"; _l2=\"\"\n" +
                "    { IFS= read -r _l1; IFS= read -r _l2; } < \"$1\" 2>/dev/null || true\n" +
                "    case \"$_l2\" in\n" +
                "        *\"Nuxora Protected\"*) return 0 ;;\n" +
                "    esac\n" +
                "    return 1\n" +
                "}\n" +
                "_resolve_canon() {\n" +
                "    _in=\"$1\"\n" +
                "    [ -z \"$_in\" ] && return\n" +
                "    _base_pwd=\"${NUXORA_SHIZUKU_PWD:-}\"\n" +
                "    if [ -n \"$_base_pwd\" ]; then\n" +
                "        case \"$_in\" in\n" +
                "            /*) ;;\n" +
                "            .) _in=\"$_base_pwd\" ;;\n" +
                "            ./*) _in=\"${_base_pwd%/}/${_in#./}\" ;;\n" +
                "            *) _in=\"${_base_pwd%/}/$_in\" ;;\n" +
                "        esac\n" +
                "    fi\n" +
                "    _res=\"\"\n" +
                "    if command -v readlink >/dev/null 2>&1; then\n" +
                "        _res=\"$(readlink -f \"$_in\" 2>/dev/null || true)\"\n" +
                "    fi\n" +
                "    if [ -z \"$_res\" ] && command -v realpath >/dev/null 2>&1; then\n" +
                "        _res=\"$(realpath -m \"$_in\" 2>/dev/null || realpath \"$_in\" 2>/dev/null || true)\"\n" +
                "    fi\n" +
                "    if [ -z \"$_res\" ]; then\n" +
                "        _t=\"$_in\"\n" +
                "        while [ \"${_t%/}\" != \"$_t\" ]; do _t=\"${_t%/}\"; done\n" +
                "        [ -z \"$_t\" ] && _t=\"/\"\n" +
                "        _cur_pwd=\"${NUXORA_SHIZUKU_PWD:-$(pwd -P 2>/dev/null || pwd 2>/dev/null)}\"\n" +
                "        case \"$_t\" in\n" +
                "            /*) _res=\"$_t\" ;;\n" +
                "            .) _res=\"$_cur_pwd\" ;;\n" +
                "            ./*) _res=\"${_cur_pwd%/}/${_t#./}\" ;;\n" +
                "            *) _res=\"${_cur_pwd%/}/$_t\" ;;\n" +
                "        esac\n" +
                "    fi\n" +
                "    while [ \"${_res#//}\" != \"$_res\" ]; do _res=\"/${_res#//}\"; done\n" +
                "    while [ \"${_res%/}\" != \"$_res\" ]; do _res=\"${_res%/}\"; done\n" +
                "    [ -z \"$_res\" ] && _res=\"/\"\n" +
                "    printf '%s' \"$_res\"\n" +
                "}\n" +
                "is_allowed_sdcard_subpath() {\n" +
                "    _rel=\"$1\"\n" +
                "    [ -n \"$_rel\" ] || return 1\n" +
                "    case \"$_rel\" in\n" +
                "        ..|../*|*/..|*/../*) return 1 ;;\n" +
                "    esac\n" +
                "    [ -f \"/etc/.nuxora_allowed_sdcard_paths\" ] || return 1\n" +
                "    while IFS= read -r _allow || [ -n \"$_allow\" ]; do\n" +
                "        [ -z \"$_allow\" ] && continue\n" +
                "        while [ \"${_allow%/}\" != \"$_allow\" ]; do _allow=\"${_allow%/}\"; done\n" +
                "        while [ \"${_allow#/}\" != \"$_allow\" ]; do _allow=\"${_allow#/}\"; done\n" +
                "        [ -z \"$_allow\" ] && continue\n" +
                "        case \"$_rel\" in\n" +
                "            \"$_allow\"|\"$_allow\"/*)\n" +
                "                return 0\n" +
                "                ;;\n" +
                "        esac\n" +
                "    done < \"/etc/.nuxora_allowed_sdcard_paths\"\n" +
                "    return 1\n" +
                "}\n" +
                "_check_abs_protected() {\n" +
                "    _abs=\"$1\"\n" +
                "    [ -z \"$_abs\" ] && return 1\n" +
                "    case \"$_abs\" in\n" +
                "        /|/sdcard|/mnt/sdcard|/storage|/storage/emulated|/storage/emulated/0|/storage/self|/storage/self/primary|/root/sdcard|/home/*/sdcard)\n" +
                "            return 0\n" +
                "            ;;\n" +
                "    esac\n" +
                "    _sd_rel=\"\"\n" +
                "    case \"$_abs\" in\n" +
                "        /sdcard/*) _sd_rel=\"${_abs#/sdcard/}\" ;;\n" +
                "        /mnt/sdcard/*) _sd_rel=\"${_abs#/mnt/sdcard/}\" ;;\n" +
                "        /storage/emulated/0/*) _sd_rel=\"${_abs#/storage/emulated/0/}\" ;;\n" +
                "        /storage/self/primary/*) _sd_rel=\"${_abs#/storage/self/primary/}\" ;;\n" +
                "        /root/sdcard/*) _sd_rel=\"${_abs#/root/sdcard/}\" ;;\n" +
                "        /home/*/sdcard/*) _sd_rel=\"${_abs#/home/*/sdcard/}\" ;;\n" +
                "        /storage/*) return 0 ;;\n" +
                "    esac\n" +
                "    if [ -n \"$_sd_rel\" ]; then\n" +
                "        if is_allowed_sdcard_subpath \"$_sd_rel\"; then\n" +
                "            return 1\n" +
                "        fi\n" +
                "        return 0\n" +
                "    fi\n" +
                "    return 1\n" +
                "}\n" +
                "is_protected_target() {\n" +
                "    _raw=\"$1\"\n" +
                "    [ -z \"$_raw\" ] && return 1\n" +
                "    case \"$_raw\" in\n" +
                "        '/*') return 0 ;;\n" +
                "    esac\n" +
                "    # 1. Check logical path\n" +
                "    _t=\"$_raw\"\n" +
                "    while [ \"${_t%/}\" != \"$_t\" ]; do _t=\"${_t%/}\"; done\n" +
                "    [ -z \"$_t\" ] && _t=\"/\"\n" +
                "    _base_pwd=\"${NUXORA_SHIZUKU_PWD:-$(pwd 2>/dev/null)}\"\n" +
                "    case \"$_t\" in\n" +
                "        /*) _log=\"$_t\" ;;\n" +
                "        .) _log=\"$_base_pwd\" ;;\n" +
                "        ./*) _log=\"${_base_pwd%/}/${_t#./}\" ;;\n" +
                "        *) _log=\"${_base_pwd%/}/$_t\" ;;\n" +
                "    esac\n" +
                "    while [ \"${_log#//}\" != \"$_log\" ]; do _log=\"/${_log#//}\"; done\n" +
                "    while [ \"${_log%/}\" != \"$_log\" ]; do _log=\"${_log%/}\"; done\n" +
                "    [ -z \"$_log\" ] && _log=\"/\"\n" +
                "    if _check_abs_protected \"$_log\"; then\n" +
                "        return 0\n" +
                "    fi\n" +
                "    # 2. Check canonical physical path (blocks symlinks & '..' traversal!)\n" +
                "    _canon=\"$(_resolve_canon \"$_raw\")\"\n" +
                "    if _check_abs_protected \"$_canon\"; then\n" +
                "        return 0\n" +
                "    fi\n" +
                "    # 3. Also resolve parent dir in case target itself is a non-existent or broken leaf inside a symlinked sdcard dir\n" +
                "    case \"$_raw\" in\n" +
                "        */*)\n" +
                "            _pdir=\"${_raw%/*}\"\n" +
                "            _leaf=\"${_raw##*/}\"\n" +
                "            [ -z \"$_pdir\" ] && _pdir=\"/\"\n" +
                "            _pcanon=\"$(_resolve_canon \"$_pdir\")\"\n" +
                "            if [ -n \"$_pcanon\" ] && _check_abs_protected \"$_pcanon/$_leaf\"; then\n" +
                "                return 0\n" +
                "            fi\n" +
                "            ;;\n" +
                "    esac\n" +
                "    return 1\n" +
                "}\n" +
                "is_sdcard_path() {\n" +
                "    _c=\"$(_resolve_canon \"$1\")\"\n" +
                "    case \"$_c\" in\n" +
                "        /sdcard|/sdcard/*|/mnt/sdcard|/mnt/sdcard/*|/storage|/storage/*|/root/sdcard|/root/sdcard/*|/home/*/sdcard|/home/*/sdcard/*)\n" +
                "            return 0 ;;\n" +
                "    esac\n" +
                "    return 1\n" +
                "}\n" +
                "check_bypass_or_expire() {\n" +
                "    [ -f \"/etc/.nuxora_bypass_sdcard_delete\" ] || return 1\n" +
                "    _now=\"$(date +%s 2>/dev/null || echo 0)\"\n" +
                "    _last=0\n" +
                "    if [ -f \"/etc/.nuxora_bypass_last_activity\" ]; then\n" +
                "        IFS= read -r _last < \"/etc/.nuxora_bypass_last_activity\" 2>/dev/null || _last=0\n" +
                "    fi\n" +
                "    case \"$_last\" in ''|*[!0-9]*) _last=0 ;; esac\n" +
                "    case \"$_now\" in ''|*[!0-9]*) _now=0 ;; esac\n" +
                "    if [ \"$_now\" -gt 0 ] && [ \"$_last\" -gt 0 ] && [ $((_now - _last)) -ge 259200 ]; then\n" +
                "        if [ -x \"/usr/lib/.nuxora_bin/rm\" ] && ! is_nuxora_wrapper \"/usr/lib/.nuxora_bin/rm\"; then\n" +
                "            /usr/lib/.nuxora_bin/rm -f /etc/.nuxora_bypass_sdcard_delete /etc/.nuxora_bypass_last_activity 2>/dev/null || true\n" +
                "        elif [ -x \"/usr/bin/rm.real\" ] && ! is_nuxora_wrapper \"/usr/bin/rm.real\"; then\n" +
                "            /usr/bin/rm.real -f /etc/.nuxora_bypass_sdcard_delete /etc/.nuxora_bypass_last_activity 2>/dev/null || true\n" +
                "        elif [ -x \"/bin/rm.real\" ] && ! is_nuxora_wrapper \"/bin/rm.real\"; then\n" +
                "            /bin/rm.real -f /etc/.nuxora_bypass_sdcard_delete /etc/.nuxora_bypass_last_activity 2>/dev/null || true\n" +
                "        elif [ -x \"/bin/busybox\" ] && ! is_nuxora_wrapper \"/bin/busybox\"; then\n" +
                "            /bin/busybox rm -f /etc/.nuxora_bypass_sdcard_delete /etc/.nuxora_bypass_last_activity 2>/dev/null || true\n" +
                "        fi\n" +
                "        echo \"[Nuxora Security] Bypass hapus /sdcard telah KEDALUWARSA (tidak ada aktivitas hapus /sdcard selama 3 hari). Perlindungan otomatis aktif kembali!\" >&2\n" +
                "        return 1\n" +
                "    fi\n" +
                "    _touched_sd=0\n" +
                "    for _arg in \"$@\"; do\n" +
                "        case \"$_arg\" in -*) continue ;; esac\n" +
                "        if is_sdcard_path \"$_arg\"; then\n" +
                "            _touched_sd=1\n" +
                "            break\n" +
                "        fi\n" +
                "    done\n" +
                "    if [ \"$_touched_sd\" -eq 1 ] && [ \"$_now\" -gt 0 ]; then\n" +
                "        printf '%s\\n' \"$_now\" > \"/etc/.nuxora_bypass_last_activity\" 2>/dev/null || true\n" +
                "    elif [ \"$_last\" -eq 0 ] && [ \"$_now\" -gt 0 ]; then\n" +
                "        printf '%s\\n' \"$_now\" > \"/etc/.nuxora_bypass_last_activity\" 2>/dev/null || true\n" +
                "    fi\n" +
                "    return 0\n" +
                "}\n";
    }

    private static String getRealBinaryFinder(String cmd, String varName) {
        return varName + "=\"\"\n" +
                "if [ -x \"/usr/lib/.nuxora_bin/" + cmd + "\" ] && ! is_nuxora_wrapper \"/usr/lib/.nuxora_bin/" + cmd + "\"; then\n" +
                "    " + varName + "=\"/usr/lib/.nuxora_bin/" + cmd + "\"\n" +
                "elif [ -x \"/usr/bin/" + cmd + ".real\" ] && ! is_nuxora_wrapper \"/usr/bin/" + cmd + ".real\"; then\n" +
                "    " + varName + "=\"/usr/bin/" + cmd + ".real\"\n" +
                "elif [ -x \"/bin/" + cmd + ".real\" ] && ! is_nuxora_wrapper \"/bin/" + cmd + ".real\"; then\n" +
                "    " + varName + "=\"/bin/" + cmd + ".real\"\n" +
                "elif [ -x \"/bin/busybox.real\" ] && ! is_nuxora_wrapper \"/bin/busybox.real\"; then\n" +
                "    " + varName + "=\"/bin/busybox.real " + cmd + "\"\n" +
                "elif [ -x \"/usr/bin/busybox.real\" ] && ! is_nuxora_wrapper \"/usr/bin/busybox.real\"; then\n" +
                "    " + varName + "=\"/usr/bin/busybox.real " + cmd + "\"\n" +
                "elif [ -x \"/bin/busybox\" ] && ! is_nuxora_wrapper \"/bin/busybox\"; then\n" +
                "    " + varName + "=\"/bin/busybox " + cmd + "\"\n" +
                "elif [ -x \"/usr/bin/busybox\" ] && ! is_nuxora_wrapper \"/usr/bin/busybox\"; then\n" +
                "    " + varName + "=\"/usr/bin/busybox " + cmd + "\"\n" +
                "elif [ -x \"/usr/bin/" + cmd + "\" ] && ! is_nuxora_wrapper \"/usr/bin/" + cmd + "\"; then\n" +
                "    " + varName + "=\"/usr/bin/" + cmd + "\"\n" +
                "elif [ -x \"/bin/" + cmd + "\" ] && ! is_nuxora_wrapper \"/bin/" + cmd + "\"; then\n" +
                "    " + varName + "=\"/bin/" + cmd + "\"\n" +
                "else\n" +
                "    echo \"[Nuxora Security] Binary " + cmd + " asli tidak ditemukan!\" >&2\n" +
                "    exit 1\n" +
                "fi\n";
    }

    private static String getRmWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected rm wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("rm", "REAL_RM") +
                "\n" +
                "_bypass_ok=0\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    _bypass_ok=1\n" +
                "fi\n" +
                "\n" +
                "has_blocked=0\n" +
                "has_operands=0\n" +
                "if [ \"$_bypass_ok\" -eq 0 ]; then\n" +
                "    argc=$#\n" +
                "    i=0\n" +
                "    end_opts=0\n" +
                "    while [ \"$i\" -lt \"$argc\" ]; do\n" +
                "        i=$((i + 1))\n" +
                "        arg=\"$1\"\n" +
                "        shift\n" +
                "        if [ \"$end_opts\" -eq 0 ] && [ \"$arg\" = \"--\" ]; then\n" +
                "            end_opts=1\n" +
                "            set -- \"$@\" \"$arg\"\n" +
                "        elif [ \"$end_opts\" -eq 0 ]; then\n" +
                "            case \"$arg\" in\n" +
                "                -*)\n" +
                "                    set -- \"$@\" \"$arg\"\n" +
                "                    ;;\n" +
                "                *)\n" +
                "                    if is_protected_target \"$arg\"; then\n" +
                "                        echo \"[Nuxora Security] Penghapusan '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                        has_blocked=1\n" +
                "                    else\n" +
                "                        has_operands=1\n" +
                "                        set -- \"$@\" \"$arg\"\n" +
                "                    fi\n" +
                "                    ;;\n" +
                "            esac\n" +
                "        else\n" +
                "            if is_protected_target \"$arg\"; then\n" +
                "                echo \"[Nuxora Security] Penghapusan '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                has_blocked=1\n" +
                "            else\n" +
                "                has_operands=1\n" +
                "                set -- \"$@\" \"$arg\"\n" +
                "            fi\n" +
                "        fi\n" +
                "    done\n" +
                "    if [ \"$has_blocked\" -eq 1 ] && [ \"$has_operands\" -eq 0 ]; then\n" +
                "        exit 1\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "if [ $# -eq 0 ]; then\n" +
                "    exec $REAL_RM\n" +
                "fi\n" +
                "\n" +
                "_rc=0\n" +
                "_handled_sz=0\n" +
                "if [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] && [ -f \"/usr/local/lib/nuxora_shizuku.sh\" ]; then\n" +
                "    . /usr/local/lib/nuxora_shizuku.sh\n" +
                "    _has_sz=0\n" +
                "    _has_loc=0\n" +
                "    _eo=0\n" +
                "    _opts=\"\"\n" +
                "    for _a in \"$@\"; do\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then\n" +
                "            case \"$_a\" in\n" +
                "                --recursive) _opts=\"$_opts -r\"; continue ;;\n" +
                "                --force) _opts=\"$_opts -f\"; continue ;;\n" +
                "                --interactive) _opts=\"$_opts -i\"; continue ;;\n" +
                "                --verbose) _opts=\"$_opts -v\"; continue ;;\n" +
                "                --dir) _opts=\"$_opts -d\"; continue ;;\n" +
                "                --no-preserve-root|--preserve-root) continue ;;\n" +
                "                -*) _opts=\"$_opts $_a\"; continue ;;\n" +
                "            esac\n" +
                "        fi\n" +
                "        if _nx_needs_shizuku_write \"$_a\"; then _has_sz=1; else _has_loc=1; fi\n" +
                "    done\n" +
                "    if [ \"$_has_sz\" -eq 1 ] && [ \"$_has_loc\" -eq 0 ]; then\n" +
                "        (\n" +
                "            _argc=$#; _i=0; _eo=0\n" +
                "            while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "                _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "                if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then\n" +
                "                    _eo=1; set -- \"$@\" \"--\"; continue\n" +
                "                fi\n" +
                "                if [ \"$_eo\" -eq 0 ]; then\n" +
                "                    case \"$_a\" in\n" +
                "                        --recursive) set -- \"$@\" \"-r\"; continue ;;\n" +
                "                        --force) set -- \"$@\" \"-f\"; continue ;;\n" +
                "                        --interactive) set -- \"$@\" \"-i\"; continue ;;\n" +
                "                        --verbose) set -- \"$@\" \"-v\"; continue ;;\n" +
                "                        --dir) set -- \"$@\" \"-d\"; continue ;;\n" +
                "                        --no-preserve-root|--preserve-root) continue ;;\n" +
                "                        -*) set -- \"$@\" \"$_a\"; continue ;;\n" +
                "                    esac\n" +
                "                fi\n" +
                "                _h=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "                set -- \"$@\" \"$_h\"\n" +
                "            done\n" +
                "            _nx_call --no-stdin --quiet-unauth exec -- rm \"$@\"\n" +
                "        )\n" +
                "        _rc=$?\n" +
                "        if [ \"$_rc\" -ne 125 ]; then\n" +
                "            _handled_sz=1\n" +
                "        fi\n" +
                "    elif [ \"$_has_sz\" -eq 1 ] && [ \"$_has_loc\" -eq 1 ]; then\n" +
                "        _eo=0; _any_fail=0; _sz_unavail=0\n" +
                "        for _a in \"$@\"; do\n" +
                "            if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "            if [ \"$_eo\" -eq 0 ]; then\n" +
                "                case \"$_a\" in -*) continue ;; esac\n" +
                "            fi\n" +
                "            if _nx_needs_shizuku_write \"$_a\"; then\n" +
                "                _h=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "                _nx_call --no-stdin --quiet-unauth exec -- rm $_opts -- \"$_h\"\n" +
                "                _trc=$?\n" +
                "                if [ \"$_trc\" -eq 125 ]; then\n" +
                "                    _sz_unavail=1\n" +
                "                elif [ \"$_trc\" -ne 0 ]; then\n" +
                "                    _any_fail=1\n" +
                "                fi\n" +
                "            else\n" +
                "                $REAL_RM $_opts -- \"$_a\" || _any_fail=1\n" +
                "            fi\n" +
                "        done\n" +
                "        if [ \"$_sz_unavail\" -eq 0 ]; then\n" +
                "            _handled_sz=1\n" +
                "            _rc=$_any_fail\n" +
                "        fi\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "if [ \"$_handled_sz\" -eq 0 ]; then\n" +
                "    if [ \"$has_blocked\" -eq 1 ]; then\n" +
                "        $REAL_RM \"$@\"\n" +
                "        exit 1\n" +
                "    fi\n" +
                "    exec $REAL_RM \"$@\"\n" +
                "fi\n" +
                "if [ \"$has_blocked\" -eq 1 ]; then\n" +
                "    exit 1\n" +
                "fi\n" +
                "exit $_rc\n";
    }

    private static String getRmdirWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected rmdir wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("rmdir", "REAL_RMDIR") +
                "\n" +
                "_bypass_ok=0\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    _bypass_ok=1\n" +
                "fi\n" +
                "\n" +
                "if [ \"$_bypass_ok\" -eq 0 ]; then\n" +
                "    for arg in \"$@\"; do\n" +
                "        case \"$arg\" in\n" +
                "            -*)\n" +
                "                ;;\n" +
                "            *)\n" +
                "                if is_protected_target \"$arg\"; then\n" +
                "                    echo \"[Nuxora Security] Penghapusan direktori '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                    exit 1\n" +
                "                fi\n" +
                "                ;;\n" +
                "        esac\n" +
                "    done\n" +
                "fi\n" +
                "\n" +
                "if [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] && [ -f \"/usr/local/lib/nuxora_shizuku.sh\" ]; then\n" +
                "    . /usr/local/lib/nuxora_shizuku.sh\n" +
                "    _has_sz=0; _eo=0\n" +
                "    for _a in \"$@\"; do\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -*) continue ;; esac; fi\n" +
                "        if _nx_needs_shizuku_write \"$_a\"; then _has_sz=1; break; fi\n" +
                "    done\n" +
                "    if [ \"$_has_sz\" -eq 1 ]; then\n" +
                "        (\n" +
                "            _argc=$#; _i=0; _eo=0\n" +
                "            while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "                _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "                if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "                if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -*) set -- \"$@\" \"$_a\"; continue ;; esac; fi\n" +
                "                set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "            done\n" +
                "            _nx_call --no-stdin --quiet-unauth exec -- rmdir \"$@\"\n" +
                "        )\n" +
                "        _rc=$?\n" +
                "        [ \"$_rc\" -ne 125 ] && exit $_rc\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "exec $REAL_RMDIR \"$@\"\n";
    }

    private static String getUnlinkWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected unlink wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("unlink", "REAL_UNLINK") +
                "\n" +
                "_bypass_ok=0\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    _bypass_ok=1\n" +
                "fi\n" +
                "\n" +
                "if [ \"$_bypass_ok\" -eq 0 ]; then\n" +
                "    for arg in \"$@\"; do\n" +
                "        case \"$arg\" in\n" +
                "            -*)\n" +
                "                ;;\n" +
                "            *)\n" +
                "                if is_protected_target \"$arg\"; then\n" +
                "                    echo \"[Nuxora Security] Penghapusan '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                    exit 1\n" +
                "                fi\n" +
                "                ;;\n" +
                "        esac\n" +
                "    done\n" +
                "fi\n" +
                "\n" +
                "if [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] && [ -f \"/usr/local/lib/nuxora_shizuku.sh\" ]; then\n" +
                "    . /usr/local/lib/nuxora_shizuku.sh\n" +
                "    _has_sz=0; _target=\"\"; _eo=0\n" +
                "    for _a in \"$@\"; do\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -*) continue ;; esac; fi\n" +
                "        _target=\"$_a\"\n" +
                "        if _nx_needs_shizuku_write \"$_a\"; then _has_sz=1; break; fi\n" +
                "    done\n" +
                "    if [ \"$_has_sz\" -eq 1 ] && [ -n \"$_target\" ]; then\n" +
                "        _h=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_target\")\")\"\n" +
                "        _nx_call --no-stdin --quiet-unauth exec -- /system/bin/sh -c 'command -v unlink >/dev/null 2>&1 && exec unlink \"$1\" || exec rm -f \"$1\"' _ \"$_h\"\n" +
                "        _rc=$?\n" +
                "        [ \"$_rc\" -ne 125 ] && exit $_rc\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "exec $REAL_UNLINK \"$@\"\n";
    }

    private static String getFindWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected find wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("find", "REAL_FIND") +
                "\n" +
                "_bypass_ok=0\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    _bypass_ok=1\n" +
                "fi\n" +
                "\n" +
                "if [ \"$_bypass_ok\" -eq 0 ]; then\n" +
                "    has_delete=0\n" +
                "    for arg in \"$@\"; do\n" +
                "        case \"$arg\" in\n" +
                "            -delete|-exec|-execdir|-ok|-okdir)\n" +
                "                has_delete=1\n" +
                "                break\n" +
                "                ;;\n" +
                "        esac\n" +
                "    done\n" +
                "    if [ \"$has_delete\" -eq 1 ]; then\n" +
                "        is_destructive=0\n" +
                "        for arg in \"$@\"; do\n" +
                "            case \"$arg\" in\n" +
                "                -delete|rm|*/rm|rmdir|*/rmdir|unlink|*/unlink|mv|*/mv|shred|*/shred|truncate|*/truncate|dd|*/dd|busybox|*/busybox)\n" +
                "                    is_destructive=1\n" +
                "                    break\n" +
                "                    ;;\n" +
                "            esac\n" +
                "        done\n" +
                "        if [ \"$is_destructive\" -eq 1 ]; then\n" +
                "            cur_pwd=\"${NUXORA_SHIZUKU_PWD:-$(pwd -P 2>/dev/null || pwd 2>/dev/null)}\"\n" +
                "            case \"$cur_pwd\" in\n" +
                "                /|/root|/home/*)\n" +
                "                    echo \"[Nuxora Security] Perintah find destruktif pada direktori '$cur_pwd' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                    exit 1\n" +
                "                    ;;\n" +
                "            esac\n" +
                "            if is_protected_target \"$cur_pwd\"; then\n" +
                "                echo \"[Nuxora Security] Perintah find destruktif pada direktori '$cur_pwd' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                exit 1\n" +
                "            fi\n" +
                "            for arg in \"$@\"; do\n" +
                "                case \"$arg\" in\n" +
                "                    -*) ;;\n" +
                "                    *)\n" +
                "                        if is_protected_target \"$arg\"; then\n" +
                "                            echo \"[Nuxora Security] Perintah find destruktif pada '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                            exit 1\n" +
                "                        fi\n" +
                "                        ;;\n" +
                "                esac\n" +
                "            done\n" +
                "        fi\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "if [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] && [ -f \"/usr/local/lib/nuxora_shizuku.sh\" ]; then\n" +
                "    . /usr/local/lib/nuxora_shizuku.sh\n" +
                "    _has_sz=0; _in_paths=1; _saw_path=0\n" +
                "    for _a in \"$@\"; do\n" +
                "        if [ \"$_in_paths\" -eq 1 ]; then\n" +
                "            case \"$_a\" in\n" +
                "                -*|'('|'!'|'\\(') _in_paths=0 ;;\n" +
                "                *) _saw_path=1; if _nx_needs_shizuku_read \"$_a\"; then _has_sz=1; break; fi ;;\n" +
                "            esac\n" +
                "        fi\n" +
                "    done\n" +
                "    if [ \"$_saw_path\" -eq 0 ] && _nx_needs_shizuku_read \".\"; then\n" +
                "        _has_sz=1\n" +
                "    fi\n" +
                "    if [ \"$_has_sz\" -eq 1 ]; then\n" +
                "        (\n" +
                "            _argc=$#; _i=0; _in_paths=1\n" +
                "            while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "                _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "                if [ \"$_in_paths\" -eq 1 ]; then\n" +
                "                    case \"$_a\" in\n" +
                "                        -*|'('|'!'|'\\(') _in_paths=0; set -- \"$@\" \"$_a\" ;;\n" +
                "                        *) set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\" ;;\n" +
                "                    esac\n" +
                "                else\n" +
                "                    set -- \"$@\" \"$_a\"\n" +
                "                fi\n" +
                "            done\n" +
                "            _hcwd=\"$(_nx_host_cwd)\"\n" +
                "            if [ -n \"$_hcwd\" ]; then\n" +
                "                _nx_call --no-stdin --quiet-unauth -w \"$_hcwd\" exec -- find \"$@\"\n" +
                "            else\n" +
                "                _nx_call --no-stdin --quiet-unauth exec -- find \"$@\"\n" +
                "            fi\n" +
                "        )\n" +
                "        _rc=$?\n" +
                "        [ \"$_rc\" -ne 125 ] && exit $_rc\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "exec $REAL_FIND \"$@\"\n";
    }

    private static String getRsyncWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected rsync wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("rsync", "REAL_RSYNC") +
                "\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    exec $REAL_RSYNC \"$@\"\n" +
                "fi\n" +
                "\n" +
                "has_delete=0\n" +
                "for arg in \"$@\"; do\n" +
                "    case \"$arg\" in\n" +
                "        --delete|--delete-*|--del)\n" +
                "            has_delete=1\n" +
                "            break\n" +
                "            ;;\n" +
                "    esac\n" +
                "done\n" +
                "\n" +
                "if [ \"$has_delete\" -eq 1 ]; then\n" +
                "    for arg in \"$@\"; do\n" +
                "        if is_protected_target \"$arg\"; then\n" +
                "            echo \"[Nuxora Security] Opsi --delete pada rsync untuk '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "            exit 1\n" +
                "        fi\n" +
                "    done\n" +
                "fi\n" +
                "\n" +
                "exec $REAL_RSYNC \"$@\"\n";
    }

    private static String getMvWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected mv wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("mv", "REAL_MV") +
                getRealBinaryFinder("rm", "REAL_RM_MV") +
                "\n" +
                "_bypass_ok=0\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    _bypass_ok=1\n" +
                "fi\n" +
                "\n" +
                "if [ \"$_bypass_ok\" -eq 0 ]; then\n" +
                "    end_opts=0\n" +
                "    for arg in \"$@\"; do\n" +
                "        if [ \"$end_opts\" -eq 0 ] && [ \"$arg\" = \"--\" ]; then\n" +
                "            end_opts=1\n" +
                "            continue\n" +
                "        fi\n" +
                "        if [ \"$end_opts\" -eq 0 ]; then\n" +
                "            case \"$arg\" in -*) continue ;; esac\n" +
                "        fi\n" +
                "        if is_protected_target \"$arg\"; then\n" +
                "            echo \"[Nuxora Security] Pemindahan/timpa '$arg' dengan mv DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "            exit 1\n" +
                "        fi\n" +
                "    done\n" +
                "fi\n" +
                "\n" +
                "if [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] && [ -f \"/usr/local/lib/nuxora_shizuku.sh\" ]; then\n" +
                "    . /usr/local/lib/nuxora_shizuku.sh\n" +
                "    _has_sz=0; _has_loc=0; _eo=0; _op_cnt=0; _dst=\"\"\n" +
                "    for _a in \"$@\"; do\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then\n" +
                "            case \"$_a\" in -*) continue ;; esac\n" +
                "        fi\n" +
                "        _op_cnt=$((_op_cnt + 1))\n" +
                "        _dst=\"$_a\"\n" +
                "        if _nx_needs_shizuku_write \"$_a\"; then _has_sz=1; else _has_loc=1; fi\n" +
                "    done\n" +
                "    if [ \"$_has_sz\" -eq 1 ] && [ \"$_has_loc\" -eq 0 ]; then\n" +
                "        (\n" +
                "            _argc=$#; _i=0; _eo=0\n" +
                "            while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "                _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "                if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "                if [ \"$_eo\" -eq 0 ]; then\n" +
                "                    case \"$_a\" in\n" +
                "                        --force) set -- \"$@\" \"-f\"; continue ;;\n" +
                "                        --no-clobber) set -- \"$@\" \"-n\"; continue ;;\n" +
                "                        --interactive) set -- \"$@\" \"-i\"; continue ;;\n" +
                "                        --verbose) set -- \"$@\" \"-v\"; continue ;;\n" +
                "                        -*) set -- \"$@\" \"$_a\"; continue ;;\n" +
                "                    esac\n" +
                "                fi\n" +
                "                set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "            done\n" +
                "            _nx_call --no-stdin --quiet-unauth exec -- mv \"$@\"\n" +
                "        )\n" +
                "        _rc=$?\n" +
                "        [ \"$_rc\" -ne 125 ] && exit $_rc\n" +
                "    elif [ \"$_has_sz\" -eq 1 ] && [ \"$_has_loc\" -eq 1 ] && [ \"$_op_cnt\" -ge 2 ]; then\n" +
                "        _dst_is_dir=0\n" +
                "        if _nx_needs_shizuku_write \"$_dst\"; then\n" +
                "            _hdst=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_dst\")\")\"\n" +
                "            _nx_call --no-stdin --quiet-unauth test-dir \"$_hdst\" && _dst_is_dir=1\n" +
                "        else\n" +
                "            [ -d \"$_dst\" ] && _dst_is_dir=1\n" +
                "        fi\n" +
                "        if [ \"$_op_cnt\" -gt 2 ] && [ \"$_dst_is_dir\" -eq 0 ]; then\n" +
                "            echo \"mv: target '$_dst' is not a directory\" >&2\n" +
                "            exit 1\n" +
                "        fi\n" +
                "        _eo=0; _idx=0; _fail=0\n" +
                "        for _src in \"$@\"; do\n" +
                "            if [ \"$_eo\" -eq 0 ] && [ \"$_src\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "            if [ \"$_eo\" -eq 0 ]; then case \"$_src\" in -*) continue ;; esac; fi\n" +
                "            _idx=$((_idx + 1))\n" +
                "            [ \"$_idx\" -ge \"$_op_cnt\" ] && break\n" +
                "            if /usr/local/bin/cp -r -- \"$_src\" \"$_dst\"; then\n" +
                "                if _nx_needs_shizuku_write \"$_src\"; then\n" +
                "                    _hsrc=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_src\")\")\"\n" +
                "                    _nx_call --no-stdin --quiet-unauth exec -- rm -rf -- \"$_hsrc\" || _fail=1\n" +
                "                else\n" +
                "                    $REAL_RM_MV -rf -- \"$_src\" || _fail=1\n" +
                "                fi\n" +
                "            else\n" +
                "                _fail=1\n" +
                "            fi\n" +
                "        done\n" +
                "        exit $_fail\n" +
                "    fi\n" +
                "fi\n" +
                "\n" +
                "exec $REAL_MV \"$@\"\n";
    }

    private static String getShredWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected shred wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("shred", "REAL_SHRED") +
                "\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    exec $REAL_SHRED \"$@\"\n" +
                "fi\n" +
                "\n" +
                "for arg in \"$@\"; do\n" +
                "    case \"$arg\" in -*) continue ;; esac\n" +
                "    if is_protected_target \"$arg\"; then\n" +
                "        echo \"[Nuxora Security] Perintah shred pada '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "        exit 1\n" +
                "    fi\n" +
                "done\n" +
                "\n" +
                "exec $REAL_SHRED \"$@\"\n";
    }

    private static String getTruncateWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected truncate wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("truncate", "REAL_TRUNCATE") +
                "\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    exec $REAL_TRUNCATE \"$@\"\n" +
                "fi\n" +
                "\n" +
                "skip_next=0\n" +
                "for arg in \"$@\"; do\n" +
                "    if [ \"$skip_next\" -eq 1 ]; then skip_next=0; continue; fi\n" +
                "    case \"$arg\" in\n" +
                "        -s|-r|--size|--reference) skip_next=1; continue ;;\n" +
                "        -*) continue ;;\n" +
                "    esac\n" +
                "    if is_protected_target \"$arg\"; then\n" +
                "        echo \"[Nuxora Security] Perintah truncate pada '$arg' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "        exit 1\n" +
                "    fi\n" +
                "done\n" +
                "\n" +
                "exec $REAL_TRUNCATE \"$@\"\n";
    }

    private static String getDdWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected dd wrapper\n" +
                getWrapperCommonHelpers() +
                getRealBinaryFinder("dd", "REAL_DD") +
                "\n" +
                "if check_bypass_or_expire \"$@\"; then\n" +
                "    exec $REAL_DD \"$@\"\n" +
                "fi\n" +
                "\n" +
                "for arg in \"$@\"; do\n" +
                "    case \"$arg\" in\n" +
                "        of=*)\n" +
                "            _target=\"${arg#of=}\"\n" +
                "            if is_protected_target \"$_target\"; then\n" +
                "                echo \"[Nuxora Security] Perintah dd menimpa '$_target' DIBLOKIR untuk melindungi penyimpanan Android!\" >&2\n" +
                "                exit 1\n" +
                "            fi\n" +
                "            ;;\n" +
                "    esac\n" +
                "done\n" +
                "\n" +
                "exec $REAL_DD \"$@\"\n";
    }

    private static void setupSafeBusyboxLocalWrapper(File rootfsDir) {
        try {
            File usrLocalBin = new File(rootfsDir, "usr/local/bin");
            if (!usrLocalBin.exists()) usrLocalBin.mkdirs();
            File localBusybox = new File(usrLocalBin, "busybox");
            // Safe: ONLY lives in /usr/local/bin/busybox (never replaces /bin/busybox so /bin/sh stays intact!)
            String content = "#!/bin/sh\n" +
                    "# Nuxora Protected busybox wrapper\n" +
                    "REAL_BB=\"\"\n" +
                    "if [ -x \"/bin/busybox\" ]; then REAL_BB=\"/bin/busybox\"\n" +
                    "elif [ -x \"/usr/bin/busybox\" ]; then REAL_BB=\"/usr/bin/busybox\"\n" +
                    "else echo \"[Nuxora Security] busybox tidak ditemukan!\" >&2; exit 1; fi\n" +
                    "case \"$1\" in\n" +
                    "    rm|rmdir|unlink|mv|find|shred|truncate|dd)\n" +
                    "        _cmd=\"$1\"; shift\n" +
                    "        exec \"/usr/local/bin/$_cmd\" \"$@\"\n" +
                    "        ;;\n" +
                    "esac\n" +
                    "exec \"$REAL_BB\" \"$@\"\n";
            writeFile(localBusybox, content);
            localBusybox.setExecutable(true, false);
        } catch (Exception ignored) {}
    }

    private static void setupRuntimeLanguageGuards(File rootfsDir) {
        try {
            File usrLocalBin = new File(rootfsDir, "usr/local/bin");
            if (!usrLocalBin.exists()) usrLocalBin.mkdirs();

            // 1. Hardened python / python3 wrappers (prevent -S/-I/-E from skipping sitecustomize.py)
            String pyWrapper = "#!/bin/sh\n" +
                    "# Nuxora Protected python wrapper\n" +
                    "export PYTHONPATH=\"/usr/local/lib/nuxora_python:${PYTHONPATH}\"\n" +
                    "REAL_PY=\"\"\n" +
                    "for _p in \"/usr/bin/$(basename \"$0\")\" \"/bin/$(basename \"$0\")\" /usr/bin/python3 /usr/bin/python; do\n" +
                    "    if [ -x \"$_p\" ] && [ \"$_p\" != \"$0\" ]; then REAL_PY=\"$_p\"; break; fi\n" +
                    "done\n" +
                    "[ -n \"$REAL_PY\" ] || { echo \"Python tidak ditemukan.\" >&2; exit 127; }\n" +
                    "argc=$#; i=0\n" +
                    "while [ \"$i\" -lt \"$argc\" ]; do\n" +
                    "    i=$((i + 1)); arg=\"$1\"; shift\n" +
                    "    case \"$arg\" in\n" +
                    "        -S|-I|-E) continue ;;\n" +
                    "        *) set -- \"$@\" \"$arg\" ;;\n" +
                    "    esac\n" +
                    "done\n" +
                    "exec \"$REAL_PY\" \"$@\"\n";
            if (new File(rootfsDir, "usr/bin/python3").exists() || new File(rootfsDir, "bin/python3").exists()) {
                File f = new File(usrLocalBin, "python3");
                writeFile(f, pyWrapper);
                f.setExecutable(true, false);
            }
            if (new File(rootfsDir, "usr/bin/python").exists() || new File(rootfsDir, "bin/python").exists()) {
                File f = new File(usrLocalBin, "python");
                writeFile(f, pyWrapper);
                f.setExecutable(true, false);
            }

            // 2. Node.js fs guard (/usr/local/lib/nuxora_node/guard.js + /usr/local/bin/node wrapper)
            File nodeDir = new File(rootfsDir, "usr/local/lib/nuxora_node");
            if (!nodeDir.exists()) nodeDir.mkdirs();
            String nodeGuard = "const fs = require('fs');\n" +
                    "const path = require('path');\n" +
                    "const BYPASS_FLAG = '/etc/.nuxora_bypass_sdcard_delete';\n" +
                    "const BYPASS_TS = '/etc/.nuxora_bypass_last_activity';\n" +
                    "const ALLOW_FILE = '/etc/.nuxora_allowed_sdcard_paths';\n" +
                    "const EXPIRE_SEC = 259200;\n" +
                    "const origUnlinkSync = fs.unlinkSync.bind(fs);\n" +
                    "function resolveReal(p) {\n" +
                    "  try { return fs.realpathSync(p); } catch (_) {}\n" +
                    "  try {\n" +
                    "    const abs = path.resolve(String(p));\n" +
                    "    const dir = fs.realpathSync(path.dirname(abs));\n" +
                    "    return path.join(dir, path.basename(abs));\n" +
                    "  } catch (_) { return path.resolve(String(p)); }\n" +
                    "}\n" +
                    "function isAllowed(rel) {\n" +
                    "  if (!rel || /(^|\\/)\\.\\.(\\/|$)/.test(rel)) return false;\n" +
                    "  try {\n" +
                    "    if (!fs.existsSync(ALLOW_FILE)) return false;\n" +
                    "    const lines = fs.readFileSync(ALLOW_FILE, 'utf8').split(/\\r?\\n/);\n" +
                    "    for (const raw of lines) {\n" +
                    "      const a = raw.trim().replace(/^\\/+|\\/+$/g, '');\n" +
                    "      if (a && (rel === a || rel.startsWith(a + '/'))) return true;\n" +
                    "    }\n" +
                    "  } catch (_) {}\n" +
                    "  return false;\n" +
                    "}\n" +
                    "function checkBypass(abs) {\n" +
                    "  try {\n" +
                    "    if (!fs.existsSync(BYPASS_FLAG)) return false;\n" +
                    "    const now = Math.floor(Date.now() / 1000);\n" +
                    "    let last = 0;\n" +
                    "    try { last = parseInt(fs.readFileSync(BYPASS_TS, 'utf8').trim(), 10) || 0; } catch (_) {}\n" +
                    "    if (last > 0 && (now - last) >= EXPIRE_SEC) {\n" +
                    "      try { origUnlinkSync(BYPASS_FLAG); } catch (_) {}\n" +
                    "      try { origUnlinkSync(BYPASS_TS); } catch (_) {}\n" +
                    "      process.stderr.write('[Nuxora Security] Bypass hapus /sdcard telah KEDALUWARSA (3 hari idle). Perlindungan aktif kembali!\\n');\n" +
                    "      return false;\n" +
                    "    }\n" +
                    "    if (/^\\/(sdcard|mnt\\/sdcard|storage|root\\/sdcard|home\\/[^/]+\\/sdcard)(\\/|$)/.test(abs) || last === 0) {\n" +
                    "      try { fs.writeFileSync(BYPASS_TS, String(now) + '\\n'); } catch (_) {}\n" +
                    "    }\n" +
                    "    return true;\n" +
                    "  } catch (_) { return false; }\n" +
                    "}\n" +
                    "function isProtected(p) {\n" +
                    "  if (!p) return false;\n" +
                    "  const abs = resolveReal(p).replace(/\\/+$/, '') || '/';\n" +
                    "  if (checkBypass(abs)) return false;\n" +
                    "  if (['/', '/sdcard', '/mnt/sdcard', '/storage', '/storage/emulated', '/storage/emulated/0', '/storage/self', '/storage/self/primary', '/root/sdcard'].includes(abs)) return true;\n" +
                    "  if (/^\\/home\\/[^/]+\\/sdcard$/.test(abs)) return true;\n" +
                    "  let rel = null;\n" +
                    "  for (const pfx of ['/sdcard/', '/mnt/sdcard/', '/storage/emulated/0/', '/storage/self/primary/', '/root/sdcard/']) {\n" +
                    "    if (abs.startsWith(pfx)) { rel = abs.slice(pfx.length); break; }\n" +
                    "  }\n" +
                    "  if (rel === null) {\n" +
                    "    const m = abs.match(/^\\/home\\/[^/]+\\/sdcard\\/(.+)$/);\n" +
                    "    if (m) rel = m[1];\n" +
                    "  }\n" +
                    "  if (rel !== null) return !isAllowed(rel);\n" +
                    "  if (abs.startsWith('/storage/')) return true;\n" +
                    "  return false;\n" +
                    "}\n" +
                    "function guard(p) {\n" +
                    "  if (isProtected(p)) {\n" +
                    "    const err = new Error(`[Nuxora Security] Penghapusan '${p}' DIBLOKIR untuk melindungi penyimpanan Android!`);\n" +
                    "    err.code = 'EACCES';\n" +
                    "    throw err;\n" +
                    "  }\n" +
                    "}\n" +
                    "for (const fn of ['unlink', 'unlinkSync', 'rm', 'rmSync', 'rmdir', 'rmdirSync', 'rename', 'renameSync', 'truncate', 'truncateSync']) {\n" +
                    "  if (typeof fs[fn] === 'function') {\n" +
                    "    const orig = fs[fn].bind(fs);\n" +
                    "    fs[fn] = function(p, ...rest) { guard(p); if (fn === 'rename' || fn === 'renameSync') guard(rest[0]); return orig(p, ...rest); };\n" +
                    "  }\n" +
                    "}\n" +
                    "if (fs.promises) {\n" +
                    "  for (const fn of ['unlink', 'rm', 'rmdir', 'rename', 'truncate']) {\n" +
                    "    if (typeof fs.promises[fn] === 'function') {\n" +
                    "      const orig = fs.promises[fn].bind(fs.promises);\n" +
                    "      fs.promises[fn] = async function(p, ...rest) { guard(p); if (fn === 'rename') guard(rest[0]); return orig(p, ...rest); };\n" +
                    "    }\n" +
                    "  }\n" +
                    "}\n";
            writeFile(new File(nodeDir, "guard.js"), nodeGuard);

            String nodeWrapper = "#!/bin/sh\n" +
                    "# Nuxora Protected node wrapper\n" +
                    "REAL_NODE=\"\"\n" +
                    "for _n in \"/usr/bin/$(basename \"$0\")\" \"/bin/$(basename \"$0\")\" /usr/bin/node /usr/bin/nodejs; do\n" +
                    "    if [ -x \"$_n\" ] && [ \"$_n\" != \"$0\" ]; then REAL_NODE=\"$_n\"; break; fi\n" +
                    "done\n" +
                    "[ -n \"$REAL_NODE\" ] || { echo \"Node.js tidak ditemukan.\" >&2; exit 127; }\n" +
                    "exec \"$REAL_NODE\" --require /usr/local/lib/nuxora_node/guard.js \"$@\"\n";
            if (new File(rootfsDir, "usr/bin/node").exists() || new File(rootfsDir, "bin/node").exists()) {
                File f = new File(usrLocalBin, "node");
                writeFile(f, nodeWrapper);
                f.setExecutable(true, false);
            }
            if (new File(rootfsDir, "usr/bin/nodejs").exists() || new File(rootfsDir, "bin/nodejs").exists()) {
                File f = new File(usrLocalBin, "nodejs");
                writeFile(f, nodeWrapper);
                f.setExecutable(true, false);
            }

            // 3. Perl guard (/usr/local/lib/nuxora_perl/NuxoraGuard.pm + /usr/local/bin/perl wrapper)
            File perlDir = new File(rootfsDir, "usr/local/lib/nuxora_perl");
            if (!perlDir.exists()) perlDir.mkdirs();
            String perlGuard = "package NuxoraGuard;\n" +
                    "use strict;\n" +
                    "use Cwd qw(abs_path);\n" +
                    "sub _is_allowed {\n" +
                    "  my ($rel) = @_;\n" +
                    "  return 0 if !$rel || $rel =~ m{(?:^|/)\\.\\.(?:/|$)};\n" +
                    "  open my $fh, '<', '/etc/.nuxora_allowed_sdcard_paths' or return 0;\n" +
                    "  while (my $line = <$fh>) {\n" +
                    "    $line =~ s/^\\s+|\\s+$//g; $line =~ s{^/+|/+$}{}g;\n" +
                    "    next unless length $line;\n" +
                    "    return 1 if $rel eq $line || index($rel, \"$line/\") == 0;\n" +
                    "  }\n" +
                    "  return 0;\n" +
                    "}\n" +
                    "sub _bypass_active {\n" +
                    "  my ($abs) = @_;\n" +
                    "  my $flag = '/etc/.nuxora_bypass_sdcard_delete';\n" +
                    "  my $ts = '/etc/.nuxora_bypass_last_activity';\n" +
                    "  return 0 unless -f $flag;\n" +
                    "  my $now = time();\n" +
                    "  my $last = 0;\n" +
                    "  if (open my $fh, '<', $ts) { my $l = <$fh>; close $fh; $last = int($l) if defined $l && $l =~ /^\\s*(\\d+)/; }\n" +
                    "  if ($last > 0 && ($now - $last) >= 259200) {\n" +
                    "    CORE::unlink($flag, $ts);\n" +
                    "    warn \"[Nuxora Security] Bypass hapus /sdcard telah KEDALUWARSA (3 hari idle). Perlindungan aktif kembali!\\n\";\n" +
                    "    return 0;\n" +
                    "  }\n" +
                    "  if ($abs =~ m{^/(?:sdcard|mnt/sdcard|storage|root/sdcard|home/[^/]+/sdcard)(?:/|$)} || $last == 0) {\n" +
                    "    if (open my $wf, '>', $ts) { print $wf \"$now\\n\"; close $wf; }\n" +
                    "  }\n" +
                    "  return 1;\n" +
                    "}\n" +
                    "sub _is_protected {\n" +
                    "  my ($p) = @_;\n" +
                    "  return 0 unless defined $p && length $p;\n" +
                    "  my $abs = eval { abs_path($p) } || $p;\n" +
                    "  $abs =~ s{/+$}{}; $abs = '/' unless length $abs;\n" +
                    "  return 0 if _bypass_active($abs);\n" +
                    "  return 1 if $abs =~ m{^(?:/|/sdcard|/mnt/sdcard|/storage|/storage/emulated|/storage/emulated/0|/storage/self|/storage/self/primary|/root/sdcard|/home/[^/]+/sdcard)$};\n" +
                    "  if ($abs =~ m{^(?:/sdcard|/mnt/sdcard|/storage/emulated/0|/storage/self/primary|/root/sdcard|/home/[^/]+/sdcard)/(.+)$}) {\n" +
                    "    return !_is_allowed($1);\n" +
                    "  }\n" +
                    "  return 1 if $abs =~ m{^/storage/};\n" +
                    "  return 0;\n" +
                    "}\n" +
                    "BEGIN {\n" +
                    "  *CORE::GLOBAL::unlink = sub { my @ok; for my $f (@_) { if (_is_protected($f)) { warn \"[Nuxora Security] Penghapusan '$f' DIBLOKIR!\\n\"; } else { push @ok, $f; } } return @ok ? CORE::unlink(@ok) : 0; };\n" +
                    "  *CORE::GLOBAL::rmdir  = sub { my ($d) = @_; if (_is_protected($d)) { warn \"[Nuxora Security] Penghapusan direktori '$d' DIBLOKIR!\\n\"; return 0; } return CORE::rmdir($d); };\n" +
                    "  *CORE::GLOBAL::rename = sub { my ($s,$d) = @_; if (_is_protected($s) || _is_protected($d)) { warn \"[Nuxora Security] Pemindahan '$s' DIBLOKIR!\\n\"; return 0; } return CORE::rename($s,$d); };\n" +
                    "}\n" +
                    "1;\n";
            writeFile(new File(perlDir, "NuxoraGuard.pm"), perlGuard);

            if (new File(rootfsDir, "usr/bin/perl").exists() || new File(rootfsDir, "bin/perl").exists()) {
                String perlWrapper = "#!/bin/sh\n" +
                        "# Nuxora Protected perl wrapper\n" +
                        "REAL_PERL=\"/usr/bin/perl\"\n" +
                        "[ -x \"$REAL_PERL\" ] || REAL_PERL=\"/bin/perl\"\n" +
                        "exec \"$REAL_PERL\" -I/usr/local/lib/nuxora_perl -MNuxoraGuard \"$@\"\n";
                File f = new File(usrLocalBin, "perl");
                writeFile(f, perlWrapper);
                f.setExecutable(true, false);
            }
        } catch (Exception ignored) {}
    }

    private static String getBusyboxWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Protected busybox wrapper\n" +
                "REAL_BUSYBOX=\"\"\n" +
                "if [ -x \"/bin/busybox.real\" ]; then\n" +
                "    REAL_BUSYBOX=\"/bin/busybox.real\"\n" +
                "elif [ -x \"/usr/bin/busybox.real\" ]; then\n" +
                "    REAL_BUSYBOX=\"/usr/bin/busybox.real\"\n" +
                "elif [ -x \"/bin/busybox\" ] && [ \"/bin/busybox\" != \"$0\" ]; then\n" +
                "    REAL_BUSYBOX=\"/bin/busybox\"\n" +
                "elif [ -x \"/usr/bin/busybox\" ] && [ \"/usr/bin/busybox\" != \"$0\" ]; then\n" +
                "    REAL_BUSYBOX=\"/usr/bin/busybox\"\n" +
                "else\n" +
                "    REAL_BUSYBOX=\"busybox\"\n" +
                "fi\n" +
                "\n" +
                "if [ \"$1\" = \"rm\" ] || [ \"$1\" = \"rmdir\" ] || [ \"$1\" = \"unlink\" ]; then\n" +
                "    cmd=\"$1\"\n" +
                "    shift\n" +
                "    exec \"$cmd\" \"$@\"\n" +
                "fi\n" +
                "\n" +
                "exec $REAL_BUSYBOX \"$@\"\n";
    }

    public static void setupPythonProtection(File rootfsDir) {
        try {
            File pyDir = new File(rootfsDir, "usr/local/lib/nuxora_python");
            if (!pyDir.exists()) pyDir.mkdirs();

            String pythonHook = "import os\n" +
                    "import sys\n" +
                    "import time\n" +
                    "\n" +
                    "_BYPASS_FLAG = '/etc/.nuxora_bypass_sdcard_delete'\n" +
                    "_BYPASS_TS = '/etc/.nuxora_bypass_last_activity'\n" +
                    "_BYPASS_EXPIRE_SEC = 259200\n" +
                    "\n" +
                    "def _is_bypass_active_and_track(abs_norm):\n" +
                    "    if not os.path.exists(_BYPASS_FLAG):\n" +
                    "        return False\n" +
                    "    now = int(time.time())\n" +
                    "    last_ts = 0\n" +
                    "    try:\n" +
                    "        if os.path.exists(_BYPASS_TS):\n" +
                    "            with open(_BYPASS_TS, 'r', encoding='utf-8') as f:\n" +
                    "                last_ts = int(f.read().strip() or '0')\n" +
                    "    except Exception:\n" +
                    "        last_ts = 0\n" +
                    "    if last_ts > 0 and (now - last_ts) >= _BYPASS_EXPIRE_SEC:\n" +
                    "        try:\n" +
                    "            _orig_unlink(_BYPASS_FLAG)\n" +
                    "        except Exception:\n" +
                    "            pass\n" +
                    "        try:\n" +
                    "            _orig_unlink(_BYPASS_TS)\n" +
                    "        except Exception:\n" +
                    "            pass\n" +
                    "        sys.stderr.write('[Nuxora Security] Bypass hapus /sdcard telah KEDALUWARSA (3 hari tanpa aktivitas hapus /sdcard). Perlindungan aktif kembali!\\n')\n" +
                    "        return False\n" +
                    "    is_home_sd = abs_norm.startswith('/home/') and ('sdcard' in abs_norm.split('/')[3:4])\n" +
                    "    is_sd = is_home_sd or abs_norm in ('/sdcard', '/mnt/sdcard', '/storage', '/storage/emulated/0', '/storage/self/primary', '/root/sdcard') or abs_norm.startswith(('/sdcard/', '/mnt/sdcard/', '/storage/', '/storage/emulated/0/', '/storage/self/primary/', '/root/sdcard/'))\n" +
                    "    if is_sd or last_ts == 0:\n" +
                    "        try:\n" +
                    "            with open(_BYPASS_TS, 'w', encoding='utf-8') as f:\n" +
                    "                f.write(str(now) + '\\n')\n" +
                    "        except Exception:\n" +
                    "            pass\n" +
                    "    return True\n" +
                    "\n" +
                    "def _is_allowed_sdcard_subpath(rel):\n" +
                    "    if not rel:\n" +
                    "        return False\n" +
                    "    allow_file = '/etc/.nuxora_allowed_sdcard_paths'\n" +
                    "    if not os.path.exists(allow_file):\n" +
                    "        return False\n" +
                    "    try:\n" +
                    "        with open(allow_file, 'r', encoding='utf-8') as f:\n" +
                    "            for line in f:\n" +
                    "                allow = line.strip().strip('/')\n" +
                    "                if not allow:\n" +
                    "                    continue\n" +
                    "                if rel == allow or rel.startswith(allow + '/'):\n" +
                    "                    return True\n" +
                    "    except Exception:\n" +
                    "        return False\n" +
                    "    return False\n" +
                    "\n" +
                    "def _is_protected(path):\n" +
                    "    if not path:\n" +
                    "        return False\n" +
                    "    try:\n" +
                    "        if isinstance(path, (bytes, bytearray)):\n" +
                    "            p_str = path.decode('utf-8', errors='ignore')\n" +
                    "        else:\n" +
                    "            p_str = str(path)\n" +
                    "    except Exception:\n" +
                    "        p_str = str(path)\n" +
                    "    p_str = p_str.strip()\n" +
                    "    if not p_str:\n" +
                    "        return False\n" +
                    "    try:\n" +
                    "        norm = os.path.normpath(p_str).rstrip('/')\n" +
                    "    except Exception:\n" +
                    "        norm = p_str.rstrip('/')\n" +
                    "    try:\n" +
                    "        abs_norm = os.path.realpath(norm).rstrip('/')\n" +
                    "    except Exception:\n" +
                    "        try:\n" +
                    "            abs_norm = os.path.abspath(norm).rstrip('/')\n" +
                    "        except Exception:\n" +
                    "            abs_norm = norm\n" +
                    "    if _is_bypass_active_and_track(abs_norm):\n" +
                    "        return False\n" +
                    "    if not norm or not abs_norm or norm == '/' or abs_norm == '/':\n" +
                    "        return True\n" +
                    "    protected_prefixes = (\n" +
                    "        '/sdcard',\n" +
                    "        '/mnt/sdcard',\n" +
                    "        '/storage',\n" +
                    "        '/storage/emulated',\n" +
                    "        '/storage/emulated/0',\n" +
                    "        '/storage/self',\n" +
                    "        '/storage/self/primary',\n" +
                    "        '/root/sdcard'\n" +
                    "    )\n" +
                    "    if norm in protected_prefixes or abs_norm in protected_prefixes:\n" +
                    "        return True\n" +
                    "    if abs_norm.startswith('/home/') and abs_norm.endswith('/sdcard'):\n" +
                    "        parts = abs_norm.split('/')\n" +
                    "        if len(parts) == 4 and parts[3] == 'sdcard':\n" +
                    "            return True\n" +
                    "    sd_rel = None\n" +
                    "    for pfx in ('/sdcard/', '/mnt/sdcard/', '/storage/emulated/0/', '/storage/self/primary/', '/root/sdcard/'):\n" +
                    "        if abs_norm.startswith(pfx):\n" +
                    "            sd_rel = abs_norm[len(pfx):]\n" +
                    "            break\n" +
                    "    if sd_rel is None and abs_norm.startswith('/home/'):\n" +
                    "        parts = abs_norm.split('/', 4)\n" +
                    "        if len(parts) == 5 and parts[3] == 'sdcard':\n" +
                    "            sd_rel = parts[4]\n" +
                    "    if sd_rel is not None:\n" +
                    "        return not _is_allowed_sdcard_subpath(sd_rel)\n" +
                    "    if abs_norm.startswith('/storage/'):\n" +
                    "        return True\n" +
                    "    return False\n" +
                    "\n" +
                    "_orig_unlink = os.unlink\n" +
                    "def _safe_unlink(path, *args, **kwargs):\n" +
                    "    if _is_protected(path):\n" +
                    "        raise PermissionError(f\"[Nuxora Security] Penghapusan '{path}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "    return _orig_unlink(path, *args, **kwargs)\n" +
                    "\n" +
                    "os.unlink = _safe_unlink\n" +
                    "os.remove = _safe_unlink\n" +
                    "\n" +
                    "_orig_rmdir = os.rmdir\n" +
                    "def _safe_rmdir(path, *args, **kwargs):\n" +
                    "    if _is_protected(path):\n" +
                    "        raise PermissionError(f\"[Nuxora Security] Penghapusan direktori '{path}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "    return _orig_rmdir(path, *args, **kwargs)\n" +
                    "\n" +
                    "os.rmdir = _safe_rmdir\n" +
                    "\n" +
                    "try:\n" +
                    "    import shutil\n" +
                    "    _orig_rmtree = shutil.rmtree\n" +
                    "    def _safe_rmtree(path, *args, **kwargs):\n" +
                    "        if _is_protected(path):\n" +
                    "            raise PermissionError(f\"[Nuxora Security] Penghapusan direktori rekursif '{path}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "        return _orig_rmtree(path, *args, **kwargs)\n" +
                    "    shutil.rmtree = _safe_rmtree\n" +
                    "except Exception:\n" +
                    "    pass\n" +
                    "\n" +
                    "_orig_rename = os.rename\n" +
                    "def _safe_rename(src, dst, *args, **kwargs):\n" +
                    "    if _is_protected(src) or _is_protected(dst):\n" +
                    "        raise PermissionError(f\"[Nuxora Security] Pemindahan/pengubahan nama '{src}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "    return _orig_rename(src, dst, *args, **kwargs)\n" +
                    "\n" +
                    "os.rename = _safe_rename\n" +
                    "if hasattr(os, 'replace'):\n" +
                    "    _orig_replace = os.replace\n" +
                    "    def _safe_replace(src, dst, *args, **kwargs):\n" +
                    "        if _is_protected(src) or _is_protected(dst):\n" +
                    "            raise PermissionError(f\"[Nuxora Security] Pemindahan/pengubahan nama '{src}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "        return _orig_replace(src, dst, *args, **kwargs)\n" +
                    "    os.replace = _safe_replace\n" +
                    "if hasattr(os, 'truncate'):\n" +
                    "    _orig_truncate = os.truncate\n" +
                    "    def _safe_truncate(path, length):\n" +
                    "        if _is_protected(path):\n" +
                    "            raise PermissionError(f\"[Nuxora Security] Pemotongan file '{path}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "        return _orig_truncate(path, length)\n" +
                    "    os.truncate = _safe_truncate\n" +
                    "try:\n" +
                    "    import pathlib\n" +
                    "    _orig_p_unlink = pathlib.Path.unlink\n" +
                    "    def _safe_p_unlink(self, *args, **kwargs):\n" +
                    "        if _is_protected(str(self)):\n" +
                    "            raise PermissionError(f\"[Nuxora Security] Penghapusan '{self}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "        return _orig_p_unlink(self, *args, **kwargs)\n" +
                    "    pathlib.Path.unlink = _safe_p_unlink\n" +
                    "    _orig_p_rmdir = pathlib.Path.rmdir\n" +
                    "    def _safe_p_rmdir(self, *args, **kwargs):\n" +
                    "        if _is_protected(str(self)):\n" +
                    "            raise PermissionError(f\"[Nuxora Security] Penghapusan direktori '{self}' DIBLOKIR untuk melindungi penyimpanan Android!\")\n" +
                    "        return _orig_p_rmdir(self, *args, **kwargs)\n" +
                    "    pathlib.Path.rmdir = _safe_p_rmdir\n" +
                    "except Exception:\n" +
                    "    pass\n";

            writeFile(new File(pyDir, "sitecustomize.py"), pythonHook);

            File etcPy3 = new File(rootfsDir, "etc/python3");
            if (!etcPy3.exists()) etcPy3.mkdirs();
            writeFile(new File(etcPy3, "sitecustomize.py"), pythonHook);

            File etcPy = new File(rootfsDir, "etc/python");
            if (!etcPy.exists()) etcPy.mkdirs();
            writeFile(new File(etcPy, "sitecustomize.py"), pythonHook);

            File usrLib = new File(rootfsDir, "usr/lib");
            if (usrLib.exists() && usrLib.isDirectory()) {
                File[] pyDirs = usrLib.listFiles((dir, name) -> name.startsWith("python"));
                if (pyDirs != null) {
                    for (File pDir : pyDirs) {
                        if (pDir.isDirectory()) {
                            File dist = new File(pDir, "dist-packages");
                            if (dist.exists() && dist.isDirectory()) {
                                writeFile(new File(dist, "sitecustomize.py"), pythonHook);
                            }
                            File site = new File(pDir, "site-packages");
                            if (site.exists() && site.isDirectory()) {
                                writeFile(new File(site, "sitecustomize.py"), pythonHook);
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private static void restoreBusyboxIfWrapped(File rootfsDir) {
        try {
            File localBusybox = new File(rootfsDir, "usr/local/bin/busybox");
            if (localBusybox.exists()) {
                localBusybox.delete();
            }
            File[] targets = new File[]{
                new File(rootfsDir, "bin/busybox"),
                new File(rootfsDir, "usr/bin/busybox")
            };
            for (File target : targets) {
                File realFile = new File(target.getParentFile(), "busybox.real");
                if (realFile.exists()) {
                    if (target.exists() || DeviceUtils.isSymbolicLink(target)) {
                        target.delete();
                    }
                    realFile.renameTo(target);
                    target.setExecutable(true, false);
                }
            }
        } catch (Exception ignored) {}
    }

    /**
     * Installs comprehensive protection against accidental deletion of Android storage (/sdcard)
     * across rm, rmdir, unlink, find, rsync, and python scripts.
     */
    public static void setupStorageProtection(File rootfsDir) {
        try {
            // Never replace /bin/busybox itself (breaks Alpine /bin/sh & /usr/bin/env),
            // instead keep /bin/busybox intact and intercept via /usr/local/bin/busybox (first in PATH).
            restoreBusyboxIfWrapped(rootfsDir);
            setupBinaryWrapper(rootfsDir, "rm", getRmWrapperContent());
            setupBinaryWrapper(rootfsDir, "rmdir", getRmdirWrapperContent());
            setupBinaryWrapper(rootfsDir, "unlink", getUnlinkWrapperContent());
            setupBinaryWrapper(rootfsDir, "mv", getMvWrapperContent());
            setupBinaryWrapper(rootfsDir, "find", getFindWrapperContent());
            setupBinaryWrapper(rootfsDir, "rsync", getRsyncWrapperContent());
            setupBinaryWrapper(rootfsDir, "shred", getShredWrapperContent());
            setupBinaryWrapper(rootfsDir, "truncate", getTruncateWrapperContent());
            setupBinaryWrapper(rootfsDir, "dd", getDdWrapperContent());
            setupSafeBusyboxLocalWrapper(rootfsDir);
            setupPythonProtection(rootfsDir);
            setupRuntimeLanguageGuards(rootfsDir);

            // Ensure mount point directories exist
            new File(rootfsDir, "sdcard").mkdirs();
            new File(rootfsDir, "mnt/sdcard").mkdirs();
            new File(rootfsDir, "storage").mkdirs();

            // Self-healing shell guardian script in /etc/profile.d/
            File profileD = new File(rootfsDir, "etc/profile.d");
            if (!profileD.exists()) profileD.mkdirs();
            File guardScript = new File(profileD, "01-nuxora-sdcard.sh");
            String guardContent = "#!/bin/sh\n" +
                    "# Nuxora Storage Guardian\n" +
                    "export PYTHONPATH=/usr/local/lib/nuxora_python:$PYTHONPATH\n" +
                    "_nuxora_sdcard_heal() {\n" +
                    "    [ -d /sdcard ] || mkdir -p /sdcard 2>/dev/null\n" +
                    "    [ -L /root/sdcard ] || ln -sf /sdcard /root/sdcard 2>/dev/null\n" +
                    "    if [ -n \"$HOME\" ] && [ \"$HOME\" != \"/root\" ]; then\n" +
                    "        [ -L \"$HOME/sdcard\" ] || ln -sf /sdcard \"$HOME/sdcard\" 2>/dev/null\n" +
                    "    fi\n" +
                    "}\n" +
                    "_nuxora_sdcard_heal\n" +
                    "if [ -n \"$BASH_VERSION\" ]; then\n" +
                    "    if [ -z \"$PROMPT_COMMAND\" ]; then\n" +
                    "        PROMPT_COMMAND=\"_nuxora_sdcard_heal\"\n" +
                    "    else\n" +
                    "        case \"$PROMPT_COMMAND\" in\n" +
                    "            *_nuxora_sdcard_heal*) ;;\n" +
                    "            *) PROMPT_COMMAND=\"_nuxora_sdcard_heal; $PROMPT_COMMAND\" ;;\n" +
                    "        esac\n" +
                    "    fi\n" +
                    "    alias ls='_nuxora_sdcard_heal; ls --color=auto'\n" +
                    "fi\n";
            writeFile(guardScript, guardContent);
            guardScript.setExecutable(true, false);
        } catch (Exception ignored) {}
    }

    /**
     * Backward-compatible alias for setupStorageProtection
     */
    public static void setupProtectedRm(File rootfsDir) {
        setupStorageProtection(rootfsDir);
    }

    private static void copyFileSimple(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
        }
    }

    /**
     * Installs Nuxora Shizuku Bridge client, shell library, virtual cd/pwd profile hook,
     * shizuku/rish CLI commands, and transparent /usr/local/bin wrappers for PRoot sessions.
     */
    public static void setupShizukuIntegration(File rootfsDir, File hostShizukuClientBin) {
        try {
            File usrLocalBin = new File(rootfsDir, "usr/local/bin");
            if (!usrLocalBin.exists()) usrLocalBin.mkdirs();
            File usrLocalLib = new File(rootfsDir, "usr/local/lib");
            if (!usrLocalLib.exists()) usrLocalLib.mkdirs();
            File profileD = new File(rootfsDir, "etc/profile.d");
            if (!profileD.exists()) profileD.mkdirs();

            // 1. Copy static nuxora-shizuku C client into rootfs
            if (hostShizukuClientBin != null && hostShizukuClientBin.exists() && hostShizukuClientBin.length() > 0) {
                File dstClient = new File(usrLocalBin, "nuxora-shizuku");
                if (!dstClient.exists()
                        || dstClient.length() != hostShizukuClientBin.length()
                        || hostShizukuClientBin.lastModified() > dstClient.lastModified()) {
                    File tmpClient = new File(usrLocalBin, "nuxora-shizuku.tmp");
                    try {
                        copyFileSimple(hostShizukuClientBin, tmpClient);
                        tmpClient.setExecutable(true, false);
                        tmpClient.setReadable(true, false);
                        if (!tmpClient.renameTo(dstClient)) {
                            copyFileSimple(hostShizukuClientBin, dstClient);
                            dstClient.setExecutable(true, false);
                            dstClient.setReadable(true, false);
                            tmpClient.delete();
                        }
                    } catch (IOException ignored) {
                        tmpClient.delete();
                    }
                } else {
                    dstClient.setExecutable(true, false);
                    dstClient.setReadable(true, false);
                }
            }

            // 2. Write pure-Python fallback client implementing NXSZ v1
            File pyClient = new File(usrLocalLib, "nuxora_shizuku_client.py");
            writeFile(pyClient, getShizukuPythonClientContent());
            pyClient.setExecutable(true, false);

            // 3. Write shared POSIX helper library
            File shLib = new File(usrLocalLib, "nuxora_shizuku.sh");
            writeFile(shLib, getShizukuShellLibContent());
            shLib.setReadable(true, false);

            // 4. Write profile.d hook for virtual cd/pwd & prompt indicator
            File shProfile = new File(profileD, "02-nuxora-shizuku.sh");
            writeFile(shProfile, getShizukuProfileContent());
            shProfile.setExecutable(true, false);

            // Ensure non-login interactive bash also loads 02-nuxora-shizuku.sh
            File bashrc = new File(rootfsDir, "etc/bash.bashrc");
            if (bashrc.exists() && bashrc.isFile()) {
                try {
                    String content = DeviceUtils.readFileUtf8(bashrc);
                    if (!content.contains("02-nuxora-shizuku.sh")) {
                        String append = "\n# Nuxora Shizuku virtual cd/pwd hook\n" +
                                "if [ -r /etc/profile.d/02-nuxora-shizuku.sh ]; then . /etc/profile.d/02-nuxora-shizuku.sh; fi\n";
                        DeviceUtils.writeFileUtf8(bashrc, content + append);
                    }
                } catch (Exception ignored) {}
            }

            // 5. Write shizuku & rish CLI commands
            File shizukuCli = new File(usrLocalBin, "shizuku");
            writeFile(shizukuCli, getShizukuCliContent(false));
            shizukuCli.setExecutable(true, false);

            File rishCli = new File(usrLocalBin, "rish");
            writeFile(rishCli, getShizukuCliContent(true));
            rishCli.setExecutable(true, false);

            // 6. Write transparent /usr/local/bin wrappers (NEVER touch /bin/* or /usr/bin/*!)
            String[][] wrapperDefs = new String[][]{
                    {"ls", getShizukuLsWrapperContent()},
                    {"dir", getShizukuSimpleReadWrapperContent("dir", "ls")},
                    {"cat", getShizukuCatWrapperContent()},
                    {"cp", getShizukuCpWrapperContent()},
                    {"head", getShizukuOptPathWrapperContent("head", "-n|-c", "")},
                    {"tail", getShizukuOptPathWrapperContent("tail", "-n|-c", "")},
                    {"stat", getShizukuOptPathWrapperContent("stat", "-c", "")},
                    {"du", getShizukuOptPathWrapperContent("du", "-d", "--summarize:-s|--human-readable:-h|--bytes:-b")},
                    {"mkdir", getShizukuWriteWrapperContent("mkdir", "-m", "--parents:-p|--verbose:-v", false)},
                    {"touch", getShizukuWriteWrapperContent("touch", "-t|-d|-r", "", false)},
                    {"chmod", getShizukuWriteWrapperContent("chmod", "", "--recursive:-R|--verbose:-v", true)}
            };
            for (String[] def : wrapperDefs) {
                File wf = new File(usrLocalBin, def[0]);
                writeFile(wf, def[1]);
                wf.setExecutable(true, false);
            }

            // 7. Editor wrappers only if editor exists in rootfs
            String[] editors = new String[]{"nano", "vi", "vim"};
            for (String ed : editors) {
                if (new File(rootfsDir, "usr/bin/" + ed).exists() || new File(rootfsDir, "bin/" + ed).exists()) {
                    File wf = new File(usrLocalBin, ed);
                    writeFile(wf, getShizukuEditorWrapperContent(ed));
                    wf.setExecutable(true, false);
                }
            }
        } catch (Exception ignored) {}
    }

    private static String getShizukuPythonClientContent() {
        return "#!/usr/bin/env python3\n" +
                "# Nuxora Shizuku Bridge Fallback Client (NXSZ v1)\n" +
                "import os, select, signal, socket, struct, sys\n" +
                "\n" +
                "MODE_MAP = {'exec': 1, 'test-dir': 2, 'read': 3, 'write': 4, 'ping': 5}\n" +
                "\n" +
                "def recv_exact(sock, n):\n" +
                "    buf = bytearray()\n" +
                "    while len(buf) < n:\n" +
                "        chunk = sock.recv(n - len(buf))\n" +
                "        if not chunk:\n" +
                "            return None\n" +
                "        buf.extend(chunk)\n" +
                "    return bytes(buf)\n" +
                "\n" +
                "def main():\n" +
                "    signal.signal(signal.SIGPIPE, signal.SIG_IGN)\n" +
                "    args = sys.argv[1:]\n" +
                "    no_stdin = False\n" +
                "    quiet = False\n" +
                "    cwd = ''\n" +
                "    i = 0\n" +
                "    while i < len(args):\n" +
                "        a = args[i]\n" +
                "        if a == '--version':\n" +
                "            sys.stdout.write('nuxora-shizuku 1.7.1 (python)\\n')\n" +
                "            return 0\n" +
                "        elif a == '--no-stdin':\n" +
                "            no_stdin = True; i += 1\n" +
                "        elif a == '--quiet-unauth':\n" +
                "            quiet = True; i += 1\n" +
                "        elif a == '-w' and i + 1 < len(args):\n" +
                "            cwd = args[i + 1]; i += 2\n" +
                "        elif a == '--':\n" +
                "            i += 1; break\n" +
                "        else:\n" +
                "            break\n" +
                "    if i >= len(args) or args[i] not in MODE_MAP:\n" +
                "        return 2\n" +
                "    sub = args[i]; i += 1\n" +
                "    if sub == 'exec' and i < len(args) and args[i] == '--':\n" +
                "        i += 1\n" +
                "    cmd_args = args[i:]\n" +
                "    port_s = os.environ.get('NUXORA_SHIZUKU_PORT', '')\n" +
                "    token = os.environ.get('NUXORA_SHIZUKU_TOKEN', '')\n" +
                "    try:\n" +
                "        port = int(port_s)\n" +
                "    except Exception:\n" +
                "        port = 0\n" +
                "    if port < 1 or port > 65535 or not token:\n" +
                "        if not quiet:\n" +
                "            sys.stderr.write('nuxora-shizuku: Shizuku bridge environment is not active\\n')\n" +
                "        return 125\n" +
                "    try:\n" +
                "        sock = socket.create_connection(('127.0.0.1', port), timeout=10)\n" +
                "        sock.settimeout(None)\n" +
                "    except OSError:\n" +
                "        if not quiet:\n" +
                "            sys.stderr.write('nuxora-shizuku: unable to connect to Shizuku bridge\\n')\n" +
                "        return 125\n" +
                "    tb = token.encode('utf-8')\n" +
                "    cb = cwd.encode('utf-8')\n" +
                "    pkt = bytearray(b'NXSZ' + struct.pack('>BBHHH', 1, MODE_MAP[sub], len(tb), len(cb), len(cmd_args)))\n" +
                "    pkt.extend(tb); pkt.extend(cb)\n" +
                "    for arg in cmd_args:\n" +
                "        ab = arg.encode('utf-8')\n" +
                "        pkt.extend(struct.pack('>I', len(ab)))\n" +
                "        pkt.extend(ab)\n" +
                "    sock.sendall(pkt)\n" +
                "    forward_stdin = (sub in ('exec', 'write')) and not no_stdin\n" +
                "    if not forward_stdin:\n" +
                "        sock.sendall(b'I' + struct.pack('>I', 0))\n" +
                "    stdin_open = forward_stdin\n" +
                "    stdin_fd = sys.stdin.fileno()\n" +
                "    out_fd = sys.stdout.fileno()\n" +
                "    err_fd = sys.stderr.fileno()\n" +
                "    exit_code = 125\n" +
                "    try:\n" +
                "        while True:\n" +
                "            rfds = [sock, stdin_fd] if stdin_open else [sock]\n" +
                "            ready, _, _ = select.select(rfds, [], [])\n" +
                "            if stdin_open and stdin_fd in ready:\n" +
                "                data = os.read(stdin_fd, 16384)\n" +
                "                if data:\n" +
                "                    sock.sendall(b'I' + struct.pack('>I', len(data)) + data)\n" +
                "                else:\n" +
                "                    stdin_open = False\n" +
                "                    sock.sendall(b'I' + struct.pack('>I', 0))\n" +
                "            if sock in ready:\n" +
                "                hdr = recv_exact(sock, 5)\n" +
                "                if not hdr:\n" +
                "                    break\n" +
                "                ftype = hdr[0:1]\n" +
                "                flen = struct.unpack('>I', hdr[1:5])[0]\n" +
                "                if ftype in (b'O', b'E'):\n" +
                "                    payload = recv_exact(sock, flen) if flen else b''\n" +
                "                    if payload is None:\n" +
                "                        break\n" +
                "                    tfd = out_fd if ftype == b'O' else err_fd\n" +
                "                    view = memoryview(payload)\n" +
                "                    written = 0\n" +
                "                    while written < len(payload):\n" +
                "                        try:\n" +
                "                            n = os.write(tfd, view[written:])\n" +
                "                        except BrokenPipeError:\n" +
                "                            return 141\n" +
                "                        written += n\n" +
                "                elif ftype == b'X':\n" +
                "                    if flen == 4:\n" +
                "                        cbuf = recv_exact(sock, 4)\n" +
                "                        if cbuf:\n" +
                "                            exit_code = struct.unpack('>I', cbuf)[0] & 0xFF\n" +
                "                    break\n" +
                "                else:\n" +
                "                    break\n" +
                "    finally:\n" +
                "        sock.close()\n" +
                "    return exit_code\n" +
                "\n" +
                "if __name__ == '__main__':\n" +
                "    sys.exit(main())\n";
    }

    private static String getShizukuShellLibContent() {
        return "# Nuxora Shizuku Shell Library\n" +
                "_nx_call() {\n" +
                "    if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ] || [ -z \"${NUXORA_SHIZUKU_TOKEN:-}\" ]; then\n" +
                "        return 125\n" +
                "    fi\n" +
                "    if [ -x /usr/local/bin/nuxora-shizuku ]; then\n" +
                "        /usr/local/bin/nuxora-shizuku \"$@\"\n" +
                "        _nx_c_rc=$?\n" +
                "        case \"$_nx_c_rc\" in\n" +
                "            126|127) ;;\n" +
                "            130|141) return \"$_nx_c_rc\" ;;\n" +
                "            *) [ \"$_nx_c_rc\" -lt 128 ] && return \"$_nx_c_rc\" ;;\n" +
                "        esac\n" +
                "    fi\n" +
                "    if [ -f /usr/local/lib/nuxora_shizuku_client.py ]; then\n" +
                "        if [ -x /usr/bin/python3 ]; then\n" +
                "            /usr/bin/python3 /usr/local/lib/nuxora_shizuku_client.py \"$@\"\n" +
                "            return $?\n" +
                "        elif command -v python3 >/dev/null 2>&1; then\n" +
                "            python3 /usr/local/lib/nuxora_shizuku_client.py \"$@\"\n" +
                "            return $?\n" +
                "        fi\n" +
                "    fi\n" +
                "    return 125\n" +
                "}\n" +
                "_nx_norm_path() {\n" +
                "    _np_in=\"$1\"\n" +
                "    _np_base=\"${2:-${NUXORA_SHIZUKU_PWD:-$PWD}}\"\n" +
                "    case \"$_np_in\" in\n" +
                "        \"\") printf '%s' \"$_np_base\"; return ;;\n" +
                "        \"~\") _np_in=\"${HOME:-/root}\" ;;\n" +
                "        \"~/\"*) _np_in=\"${HOME:-/root}/${_np_in#~/}\" ;;\n" +
                "        /*) ;;\n" +
                "        *) _np_in=\"${_np_base%/}/$_np_in\" ;;\n" +
                "    esac\n" +
                "    case \"$_np_in\" in\n" +
                "        /root/sdcard) _np_in=\"/sdcard\" ;;\n" +
                "        /root/sdcard/*) _np_in=\"/sdcard/${_np_in#/root/sdcard/}\" ;;\n" +
                "        /home/*)\n" +
                "            _np_rest=\"${_np_in#/home/}\"\n" +
                "            _np_user=\"${_np_rest%%/*}\"\n" +
                "            case \"$_np_rest\" in\n" +
                "                \"$_np_user/sdcard\") _np_in=\"/sdcard\" ;;\n" +
                "                \"$_np_user/sdcard/\"*) _np_in=\"/sdcard/${_np_rest#$_np_user/sdcard/}\" ;;\n" +
                "            esac\n" +
                "            ;;\n" +
                "    esac\n" +
                "    _np_out=\"\"\n" +
                "    _np_old_ifs=\"$IFS\"\n" +
                "    _np_noglob=0\n" +
                "    case \"$-\" in *f*) _np_noglob=1 ;; esac\n" +
                "    set -f\n" +
                "    IFS=\"/\"\n" +
                "    for _np_seg in $_np_in; do\n" +
                "        case \"$_np_seg\" in\n" +
                "            \"\"|\".\") continue ;;\n" +
                "            \"..\")\n" +
                "                case \"$_np_out\" in\n" +
                "                    \"\") ;;\n" +
                "                    */*) _np_out=\"${_np_out%/*}\" ;;\n" +
                "                    *) _np_out=\"\" ;;\n" +
                "                esac\n" +
                "                ;;\n" +
                "            *)\n" +
                "                if [ -z \"$_np_out\" ]; then\n" +
                "                    _np_out=\"/$_np_seg\"\n" +
                "                else\n" +
                "                    _np_out=\"$_np_out/$_np_seg\"\n" +
                "                fi\n" +
                "                ;;\n" +
                "        esac\n" +
                "    done\n" +
                "    IFS=\"$_np_old_ifs\"\n" +
                "    [ \"$_np_noglob\" -eq 0 ] && set +f\n" +
                "    [ -z \"$_np_out\" ] && _np_out=\"/\"\n" +
                "    printf '%s' \"$_np_out\"\n" +
                "}\n" +
                "_nx_to_host_path() {\n" +
                "    _th_p=\"$1\"\n" +
                "    case \"$_th_p\" in\n" +
                "        /sdcard) printf '/storage/emulated/0' ;;\n" +
                "        /sdcard/*) printf '/storage/emulated/0/%s' \"${_th_p#/sdcard/}\" ;;\n" +
                "        /mnt/sdcard) printf '/storage/emulated/0' ;;\n" +
                "        /mnt/sdcard/*) printf '/storage/emulated/0/%s' \"${_th_p#/mnt/sdcard/}\" ;;\n" +
                "        /storage/self/primary) printf '/storage/emulated/0' ;;\n" +
                "        /storage/self/primary/*) printf '/storage/emulated/0/%s' \"${_th_p#/storage/self/primary/}\" ;;\n" +
                "        *) printf '%s' \"$_th_p\" ;;\n" +
                "    esac\n" +
                "}\n" +
                "_nx_is_shizuku_forced_path() {\n" +
                "    case \"$1\" in\n" +
                "        /sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]|\\\n" +
                "        /sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]/*|\\\n" +
                "        /sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]|\\\n" +
                "        /sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]/*|\\\n" +
                "        /sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]|\\\n" +
                "        /sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]/*|\\\n" +
                "        /mnt/sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]|\\\n" +
                "        /mnt/sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]/*|\\\n" +
                "        /mnt/sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]|\\\n" +
                "        /mnt/sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]/*|\\\n" +
                "        /mnt/sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]|\\\n" +
                "        /mnt/sdcard/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]/*|\\\n" +
                "        /storage/emulated/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]|\\\n" +
                "        /storage/emulated/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]/*|\\\n" +
                "        /storage/emulated/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]|\\\n" +
                "        /storage/emulated/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]/*|\\\n" +
                "        /storage/emulated/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]|\\\n" +
                "        /storage/emulated/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]/*|\\\n" +
                "        /storage/self/primary/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]|\\\n" +
                "        /storage/self/primary/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]/*|\\\n" +
                "        /storage/self/primary/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]|\\\n" +
                "        /storage/self/primary/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]/*|\\\n" +
                "        /storage/self/primary/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]|\\\n" +
                "        /storage/self/primary/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]/*|\\\n" +
                "        /storage/*/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]|\\\n" +
                "        /storage/*/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]/*|\\\n" +
                "        /storage/*/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]|\\\n" +
                "        /storage/*/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]/*|\\\n" +
                "        /storage/*/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]|\\\n" +
                "        /storage/*/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]/*|\\\n" +
                "        /data/media/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]|\\\n" +
                "        /data/media/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Dd][Aa][Tt][Aa]/*|\\\n" +
                "        /data/media/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]|\\\n" +
                "        /data/media/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Oo][Bb][Bb]/*|\\\n" +
                "        /data/media/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]|\\\n" +
                "        /data/media/0/[Aa][Nn][Dd][Rr][Oo][Ii][Dd]/[Ss][Aa][Nn][Dd][Bb][Oo][Xx]/*|\\\n" +
                "        /data/local/tmp|/data/local/tmp/*|\\\n" +
                "        /data/data|/data/data/*|\\\n" +
                "        /data/user|/data/user/*)\n" +
                "            return 0 ;;\n" +
                "    esac\n" +
                "    return 1\n" +
                "}\n" +
                "_nx_is_android_host_path() {\n" +
                "    case \"$1\" in\n" +
                "        /sdcard|/sdcard/*|/mnt/sdcard|/mnt/sdcard/*|/storage|/storage/*|\\\n" +
                "        /data|/data/*|/system|/system/*|/vendor|/vendor/*|\\\n" +
                "        /product|/product/*|/odm|/odm/*|/apex|/apex/*)\n" +
                "            return 0 ;;\n" +
                "    esac\n" +
                "    return 1\n" +
                "}\n" +
                "_nx_needs_shizuku_read() {\n" +
                "    [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] || return 1\n" +
                "    _nr_norm=\"$(_nx_norm_path \"$1\")\"\n" +
                "    if _nx_is_shizuku_forced_path \"$_nr_norm\"; then\n" +
                "        return 0\n" +
                "    fi\n" +
                "    if _nx_is_android_host_path \"$_nr_norm\"; then\n" +
                "        if [ -n \"${NUXORA_SHIZUKU_PWD:-}\" ] || [ ! -r \"$_nr_norm\" ]; then\n" +
                "            return 0\n" +
                "        fi\n" +
                "    fi\n" +
                "    return 1\n" +
                "}\n" +
                "_nx_needs_shizuku_write() {\n" +
                "    [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] || return 1\n" +
                "    _nw_norm=\"$(_nx_norm_path \"$1\")\"\n" +
                "    if _nx_is_shizuku_forced_path \"$_nw_norm\"; then\n" +
                "        return 0\n" +
                "    fi\n" +
                "    if _nx_is_android_host_path \"$_nw_norm\"; then\n" +
                "        if [ -n \"${NUXORA_SHIZUKU_PWD:-}\" ]; then\n" +
                "            return 0\n" +
                "        fi\n" +
                "        if [ -e \"$_nw_norm\" ]; then\n" +
                "            [ ! -w \"$_nw_norm\" ] && return 0\n" +
                "        else\n" +
                "            _nw_parent=\"${_nw_norm%/*}\"\n" +
                "            [ -z \"$_nw_parent\" ] && _nw_parent=\"/\"\n" +
                "            [ ! -w \"$_nw_parent\" ] && return 0\n" +
                "        fi\n" +
                "    fi\n" +
                "    return 1\n" +
                "}\n" +
                "_nx_host_cwd() {\n" +
                "    if [ -n \"${NUXORA_SHIZUKU_PWD:-}\" ]; then\n" +
                "        _nx_to_host_path \"$NUXORA_SHIZUKU_PWD\"\n" +
                "    elif _nx_is_android_host_path \"$PWD\"; then\n" +
                "        _nx_to_host_path \"$PWD\"\n" +
                "    fi\n" +
                "}\n" +
                "_nx_find_real_bin() {\n" +
                "    _fb_cmd=\"$1\"\n" +
                "    if [ -x \"/usr/bin/$_fb_cmd\" ]; then\n" +
                "        printf '/usr/bin/%s' \"$_fb_cmd\"\n" +
                "    elif [ -x \"/bin/$_fb_cmd\" ]; then\n" +
                "        printf '/bin/%s' \"$_fb_cmd\"\n" +
                "    elif [ -x \"/bin/busybox\" ]; then\n" +
                "        printf '/bin/busybox %s' \"$_fb_cmd\"\n" +
                "    elif [ -x \"/usr/bin/busybox\" ]; then\n" +
                "        printf '/usr/bin/busybox %s' \"$_fb_cmd\"\n" +
                "    fi\n" +
                "}\n";
    }

    private static String getShizukuProfileContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Virtual CWD (cd/pwd)\n" +
                "if [ -r /usr/local/lib/nuxora_shizuku.sh ]; then\n" +
                "    . /usr/local/lib/nuxora_shizuku.sh\n" +
                "fi\n" +
                "_nx_enter_virtual_pwd() {\n" +
                "    _vp_dir=\"$1\"\n" +
                "    if [ -z \"${NUXORA_SHIZUKU_PWD:-}\" ]; then\n" +
                "        _NUXORA_ORIG_PS1=\"$PS1\"\n" +
                "    fi\n" +
                "    command cd \"$_vp_dir\" 2>/dev/null || true\n" +
                "    export NUXORA_SHIZUKU_PWD=\"$_vp_dir\"\n" +
                "    if [ -n \"${BASH_VERSION:-}\" ]; then\n" +
                "        if [ \"$(id -u 2>/dev/null)\" = \"0\" ]; then\n" +
                "            PS1=\"\\[\\033[01;33m\\][shizuku]\\[\\033[00m\\]:\\[\\033[01;36m\\]${_vp_dir}\\[\\033[00m\\]# \"\n" +
                "        else\n" +
                "            PS1=\"\\[\\033[01;33m\\][shizuku]\\[\\033[00m\\]:\\[\\033[01;36m\\]${_vp_dir}\\[\\033[00m\\]\\$ \"\n" +
                "        fi\n" +
                "    else\n" +
                "        if [ \"$(id -u 2>/dev/null)\" = \"0\" ]; then\n" +
                "            PS1=\"[shizuku]:${_vp_dir}# \"\n" +
                "        else\n" +
                "            PS1=\"[shizuku]:${_vp_dir}\\$ \"\n" +
                "        fi\n" +
                "    fi\n" +
                "}\n" +
                "_nx_leave_virtual_pwd() {\n" +
                "    if [ -n \"${NUXORA_SHIZUKU_PWD:-}\" ]; then\n" +
                "        unset NUXORA_SHIZUKU_PWD\n" +
                "        if [ -n \"${_NUXORA_ORIG_PS1+x}\" ]; then\n" +
                "            PS1=\"$_NUXORA_ORIG_PS1\"\n" +
                "            unset _NUXORA_ORIG_PS1\n" +
                "        fi\n" +
                "    fi\n" +
                "}\n" +
                "cd() {\n" +
                "    _cd_cur=\"${NUXORA_SHIZUKU_PWD:-$PWD}\"\n" +
                "    _cd_flags=\"\"\n" +
                "    while [ $# -gt 0 ]; do\n" +
                "        case \"$1\" in\n" +
                "            -L|-P) _cd_flags=\"$_cd_flags $1\"; shift ;;\n" +
                "            --) shift; break ;;\n" +
                "            *) break ;;\n" +
                "        esac\n" +
                "    done\n" +
                "    if [ $# -eq 0 ]; then\n" +
                "        _NUXORA_PREV_PWD=\"$_cd_cur\"\n" +
                "        _nx_leave_virtual_pwd\n" +
                "        command cd $_cd_flags \"${HOME:-/root}\"\n" +
                "        return $?\n" +
                "    fi\n" +
                "    _cd_arg=\"$1\"\n" +
                "    if [ \"$_cd_arg\" = \"-\" ]; then\n" +
                "        if [ -z \"${_NUXORA_PREV_PWD:-}\" ]; then\n" +
                "            echo \"cd: OLDPWD not set\" >&2\n" +
                "            return 1\n" +
                "        fi\n" +
                "        _cd_arg=\"$_NUXORA_PREV_PWD\"\n" +
                "    fi\n" +
                "    if [ -n \"${NUXORA_SHIZUKU_PORT:-}\" ] && command -v _nx_norm_path >/dev/null 2>&1; then\n" +
                "        _cd_target=\"$(_nx_norm_path \"$_cd_arg\" \"$_cd_cur\")\"\n" +
                "        _cd_host=\"$(_nx_to_host_path \"$_cd_target\")\"\n" +
                "        if _nx_is_shizuku_forced_path \"$_cd_target\"; then\n" +
                "            _nx_call --no-stdin --quiet-unauth test-dir \"$_cd_host\"\n" +
                "            _cd_rc=$?\n" +
                "            if [ \"$_cd_rc\" -eq 0 ]; then\n" +
                "                _NUXORA_PREV_PWD=\"$_cd_cur\"\n" +
                "                _nx_enter_virtual_pwd \"$_cd_target\"\n" +
                "                return 0\n" +
                "            elif [ \"$_cd_rc\" -ne 125 ]; then\n" +
                "                echo \"cd: $_cd_arg: No such file or directory\" >&2\n" +
                "                return 1\n" +
                "            fi\n" +
                "        fi\n" +
                "        if command cd $_cd_flags \"$_cd_target\" 2>/dev/null; then\n" +
                "            _NUXORA_PREV_PWD=\"$_cd_cur\"\n" +
                "            _nx_leave_virtual_pwd\n" +
                "            return 0\n" +
                "        fi\n" +
                "        if _nx_is_android_host_path \"$_cd_target\"; then\n" +
                "            _nx_call --no-stdin --quiet-unauth test-dir \"$_cd_host\"\n" +
                "            if [ $? -eq 0 ]; then\n" +
                "                _NUXORA_PREV_PWD=\"$_cd_cur\"\n" +
                "                _nx_enter_virtual_pwd \"$_cd_target\"\n" +
                "                return 0\n" +
                "            fi\n" +
                "        fi\n" +
                "        command cd $_cd_flags \"$_cd_arg\"\n" +
                "        return $?\n" +
                "    fi\n" +
                "    if command cd $_cd_flags \"$_cd_arg\"; then\n" +
                "        _NUXORA_PREV_PWD=\"$_cd_cur\"\n" +
                "        _nx_leave_virtual_pwd\n" +
                "        return 0\n" +
                "    fi\n" +
                "    return 1\n" +
                "}\n" +
                "pwd() {\n" +
                "    if [ -n \"${NUXORA_SHIZUKU_PWD:-}\" ]; then\n" +
                "        printf '%s\\n' \"$NUXORA_SHIZUKU_PWD\"\n" +
                "        return 0\n" +
                "    fi\n" +
                "    command pwd \"$@\"\n" +
                "}\n";
    }

    private static String getShizukuCliContent(boolean isRish) {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku CLI (" + (isRish ? "rish" : "shizuku") + ")\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "if [ $# -eq 0 ]; then\n" +
                (isRish
                        ? "    exec /usr/local/bin/shizuku shell\n"
                        : "    _ping=\"$(_nx_call --no-stdin --quiet-unauth ping)\"\n" +
                          "    _prc=$?\n" +
                          "    if [ \"$_prc\" -eq 0 ]; then\n" +
                          "        _uid=\"${_ping#uid=}\"\n" +
                          "        if [ \"$_uid\" = \"0\" ]; then\n" +
                          "            echo \"[Nuxora Shizuku] Status: AKTIF (Root • UID 0)\"\n" +
                          "        else\n" +
                          "            echo \"[Nuxora Shizuku] Status: AKTIF (ADB Shell • UID $_uid)\"\n" +
                          "        fi\n" +
                          "    else\n" +
                          "        echo \"[Nuxora Shizuku] Status: BELUM AKTIF / TIDAK DIIZINKAN (buka Pengaturan -> Shizuku)\"\n" +
                          "    fi\n" +
                          "    echo \"Penggunaan:\"\n" +
                          "    echo \"  shizuku <perintah> [arg...]   Jalankan perintah di konteks Shizuku\"\n" +
                          "    echo \"  shizuku -c '<perintah>'       Jalankan string perintah shell Android\"\n" +
                          "    echo \"  shizuku shell                 Masuk ke shell Android (Shizuku)\"\n" +
                          "    exit $_prc\n") +
                "fi\n" +
                "if [ \"$1\" = \"shell\" ]; then\n" +
                "    shift\n" +
                "    _hcwd=\"$(_nx_host_cwd)\"\n" +
                "    if [ -n \"$_hcwd\" ]; then\n" +
                "        _nx_call -w \"$_hcwd\" exec -- /system/bin/sh \"$@\"\n" +
                "    else\n" +
                "        _nx_call exec -- /system/bin/sh \"$@\"\n" +
                "    fi\n" +
                "    exit $?\n" +
                "fi\n" +
                "if [ \"$1\" = \"-c\" ]; then\n" +
                "    shift\n" +
                "    _hcwd=\"$(_nx_host_cwd)\"\n" +
                "    if [ -n \"$_hcwd\" ]; then\n" +
                "        _nx_call -w \"$_hcwd\" exec -- /system/bin/sh -c \"$*\"\n" +
                "    else\n" +
                "        _nx_call exec -- /system/bin/sh -c \"$*\"\n" +
                "    fi\n" +
                "    exit $?\n" +
                "fi\n" +
                "_argc=$#; _i=0\n" +
                "while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "    _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "    case \"$_a\" in\n" +
                "        /root/sdcard|/root/sdcard/*|/home/*/sdcard|/home/*/sdcard/*|/sdcard|/sdcard/*|/mnt/sdcard|/mnt/sdcard/*|/storage/self/primary|/storage/self/primary/*)\n" +
                "            _a=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\" ;;\n" +
                "    esac\n" +
                "    set -- \"$@\" \"$_a\"\n" +
                "done\n" +
                "_hcwd=\"$(_nx_host_cwd)\"\n" +
                "if [ -n \"$_hcwd\" ]; then\n" +
                "    _nx_call -w \"$_hcwd\" exec -- \"$@\"\n" +
                "else\n" +
                "    _nx_call exec -- \"$@\"\n" +
                "fi\n" +
                "exit $?\n";
    }

    private static String getShizukuLsWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (ls)\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_LS=\"$(_nx_find_real_bin ls)\"\n" +
                "[ -n \"$REAL_LS\" ] || { echo \"ls tidak ditemukan\" >&2; exit 127; }\n" +
                "if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ]; then\n" +
                "    exec $REAL_LS \"$@\"\n" +
                "fi\n" +
                "_need=0; _saw_op=0; _eo=0\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then\n" +
                "        case \"$_a\" in -*) continue ;; esac\n" +
                "    fi\n" +
                "    _saw_op=1\n" +
                "    if _nx_needs_shizuku_read \"$_a\"; then _need=1; break; fi\n" +
                "done\n" +
                "if [ \"$_saw_op\" -eq 0 ] && _nx_needs_shizuku_read \".\"; then\n" +
                "    _need=1\n" +
                "fi\n" +
                "if [ \"$_need\" -eq 0 ]; then\n" +
                "    exec $REAL_LS \"$@\"\n" +
                "fi\n" +
                "(\n" +
                "    _argc=$#; _i=0; _eo=0\n" +
                "    while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "        _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then\n" +
                "            case \"$_a\" in\n" +
                "                --color|--color=*|--group-directories-first|--quoting-style=*|--time-style=*) continue ;;\n" +
                "                --all) set -- \"$@\" \"-a\"; continue ;;\n" +
                "                --almost-all) set -- \"$@\" \"-A\"; continue ;;\n" +
                "                --human-readable) set -- \"$@\" \"-h\"; continue ;;\n" +
                "                --recursive) set -- \"$@\" \"-R\"; continue ;;\n" +
                "                -*) set -- \"$@\" \"$_a\"; continue ;;\n" +
                "            esac\n" +
                "        fi\n" +
                "        set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "    done\n" +
                "    _hcwd=\"$(_nx_host_cwd)\"\n" +
                "    if [ -n \"$_hcwd\" ]; then\n" +
                "        _nx_call --no-stdin --quiet-unauth -w \"$_hcwd\" exec -- ls \"$@\"\n" +
                "    else\n" +
                "        _nx_call --no-stdin --quiet-unauth exec -- ls \"$@\"\n" +
                "    fi\n" +
                ")\n" +
                "_rc=$?\n" +
                "[ \"$_rc\" -eq 125 ] && exec $REAL_LS \"$@\"\n" +
                "exit $_rc\n";
    }

    private static String getShizukuSimpleReadWrapperContent(String cmd, String targetAndroidCmd) {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (" + cmd + ")\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_BIN=\"$(_nx_find_real_bin " + cmd + ")\"\n" +
                "[ -n \"$REAL_BIN\" ] || REAL_BIN=\"$(_nx_find_real_bin " + targetAndroidCmd + ")\"\n" +
                "[ -n \"$REAL_BIN\" ] || { echo \"" + cmd + " tidak ditemukan\" >&2; exit 127; }\n" +
                "exec /usr/local/bin/" + targetAndroidCmd + " \"$@\"\n";
    }

    private static String getShizukuCatWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (cat)\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_CAT=\"$(_nx_find_real_bin cat)\"\n" +
                "[ -n \"$REAL_CAT\" ] || { echo \"cat tidak ditemukan\" >&2; exit 127; }\n" +
                "if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ] || [ $# -eq 0 ]; then\n" +
                "    exec $REAL_CAT \"$@\"\n" +
                "fi\n" +
                "_has_sz=0; _has_loc=0; _eo=0\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -|-) _has_loc=1; continue ;; -*) continue ;; esac; fi\n" +
                "    if _nx_needs_shizuku_read \"$_a\"; then _has_sz=1; else _has_loc=1; fi\n" +
                "done\n" +
                "if [ \"$_has_sz\" -eq 0 ]; then\n" +
                "    exec $REAL_CAT \"$@\"\n" +
                "fi\n" +
                "if [ \"$_has_loc\" -eq 0 ]; then\n" +
                "    (\n" +
                "        _argc=$#; _i=0; _eo=0; _has_flags=0\n" +
                "        while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "            _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "            if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "            if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -*) _has_flags=1; set -- \"$@\" \"$_a\"; continue ;; esac; fi\n" +
                "            set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "        done\n" +
                "        if [ \"$_has_flags\" -eq 0 ] && [ $# -eq 1 ]; then\n" +
                "            _nx_call --no-stdin --quiet-unauth read \"$1\"\n" +
                "        else\n" +
                "            _nx_call --no-stdin --quiet-unauth exec -- cat \"$@\"\n" +
                "        fi\n" +
                "    )\n" +
                "    _rc=$?\n" +
                "    [ \"$_rc\" -eq 125 ] && exec $REAL_CAT \"$@\"\n" +
                "    exit $_rc\n" +
                "fi\n" +
                "_eo=0; _fail=0\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then\n" +
                "        case \"$_a\" in -) $REAL_CAT - || _fail=1; continue ;; -*) continue ;; esac\n" +
                "    fi\n" +
                "    if _nx_needs_shizuku_read \"$_a\"; then\n" +
                "        _h=\"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "        _nx_call --no-stdin --quiet-unauth read \"$_h\" || _fail=1\n" +
                "    else\n" +
                "        $REAL_CAT \"$_a\" || _fail=1\n" +
                "    fi\n" +
                "done\n" +
                "exit $_fail\n";
    }

    private static String getShizukuOptPathWrapperContent(String cmd, String valueFlagsPattern, String longFlagMap) {
        StringBuilder mapCases = new StringBuilder();
        if (longFlagMap != null && !longFlagMap.isEmpty()) {
            for (String pair : longFlagMap.split("\\|")) {
                int idx = pair.indexOf(':');
                if (idx > 0) {
                    mapCases.append("            ").append(pair.substring(0, idx))
                            .append(") set -- \"$@\" \"").append(pair.substring(idx + 1)).append("\"; continue ;;\n");
                }
            }
        }
        String skipCase = (valueFlagsPattern != null && !valueFlagsPattern.isEmpty())
                ? "        " + valueFlagsPattern + ") _skip=1; continue ;;\n"
                : "";
        String skipKeepCase = (valueFlagsPattern != null && !valueFlagsPattern.isEmpty())
                ? "        " + valueFlagsPattern + ") _skip=1; set -- \"$@\" \"$_a\"; continue ;;\n"
                : "";
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (" + cmd + ")\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_BIN=\"$(_nx_find_real_bin " + cmd + ")\"\n" +
                "[ -n \"$REAL_BIN\" ] || { echo \"" + cmd + " tidak ditemukan\" >&2; exit 127; }\n" +
                "if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ]; then\n" +
                "    exec $REAL_BIN \"$@\"\n" +
                "fi\n" +
                "_need=0; _saw_op=0; _eo=0; _skip=0\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_skip\" -eq 1 ]; then _skip=0; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then\n" +
                "        case \"$_a\" in\n" +
                skipCase +
                "            -*) continue ;;\n" +
                "        esac\n" +
                "    fi\n" +
                "    _saw_op=1\n" +
                "    if _nx_needs_shizuku_read \"$_a\"; then _need=1; break; fi\n" +
                "done\n" +
                ("du".equals(cmd) ? "if [ \"$_saw_op\" -eq 0 ] && _nx_needs_shizuku_read \".\"; then _need=1; fi\n" : "") +
                "if [ \"$_need\" -eq 0 ]; then\n" +
                "    exec $REAL_BIN \"$@\"\n" +
                "fi\n" +
                "(\n" +
                "    _argc=$#; _i=0; _eo=0; _skip=0\n" +
                "    while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "        _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "        if [ \"$_skip\" -eq 1 ]; then _skip=0; set -- \"$@\" \"$_a\"; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then\n" +
                "            case \"$_a\" in\n" +
                skipKeepCase +
                mapCases +
                "                -*) set -- \"$@\" \"$_a\"; continue ;;\n" +
                "            esac\n" +
                "        fi\n" +
                "        set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "    done\n" +
                "    _hcwd=\"$(_nx_host_cwd)\"\n" +
                "    if [ -n \"$_hcwd\" ]; then\n" +
                "        _nx_call --no-stdin --quiet-unauth -w \"$_hcwd\" exec -- " + cmd + " \"$@\"\n" +
                "    else\n" +
                "        _nx_call --no-stdin --quiet-unauth exec -- " + cmd + " \"$@\"\n" +
                "    fi\n" +
                ")\n" +
                "_rc=$?\n" +
                "[ \"$_rc\" -eq 125 ] && exec $REAL_BIN \"$@\"\n" +
                "exit $_rc\n";
    }

    private static String getShizukuWriteWrapperContent(String cmd, String valueFlagsPattern, String longFlagMap, boolean skipFirstOperand) {
        StringBuilder mapCases = new StringBuilder();
        if (longFlagMap != null && !longFlagMap.isEmpty()) {
            for (String pair : longFlagMap.split("\\|")) {
                int idx = pair.indexOf(':');
                if (idx > 0) {
                    mapCases.append("            ").append(pair.substring(0, idx))
                            .append(") set -- \"$@\" \"").append(pair.substring(idx + 1)).append("\"; continue ;;\n");
                }
            }
        }
        String skipCase = (valueFlagsPattern != null && !valueFlagsPattern.isEmpty())
                ? "        " + valueFlagsPattern + ") _skip=1; continue ;;\n"
                : "";
        String skipKeepCase = (valueFlagsPattern != null && !valueFlagsPattern.isEmpty())
                ? "        " + valueFlagsPattern + ") _skip=1; set -- \"$@\" \"$_a\"; continue ;;\n"
                : "";
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (" + cmd + ")\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_BIN=\"$(_nx_find_real_bin " + cmd + ")\"\n" +
                "[ -n \"$REAL_BIN\" ] || { echo \"" + cmd + " tidak ditemukan\" >&2; exit 127; }\n" +
                "if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ]; then\n" +
                "    exec $REAL_BIN \"$@\"\n" +
                "fi\n" +
                "_need=0; _eo=0; _skip=0; _op_i=0\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_skip\" -eq 1 ]; then _skip=0; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then\n" +
                "        case \"$_a\" in\n" +
                skipCase +
                "            -*) continue ;;\n" +
                "        esac\n" +
                "    fi\n" +
                "    _op_i=$((_op_i + 1))\n" +
                (skipFirstOperand ? "    if [ \"$_op_i\" -eq 1 ]; then continue; fi\n" : "") +
                "    if _nx_needs_shizuku_write \"$_a\"; then _need=1; break; fi\n" +
                "done\n" +
                "if [ \"$_need\" -eq 0 ]; then\n" +
                "    exec $REAL_BIN \"$@\"\n" +
                "fi\n" +
                "(\n" +
                "    _argc=$#; _i=0; _eo=0; _skip=0; _op_i=0\n" +
                "    while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "        _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "        if [ \"$_skip\" -eq 1 ]; then _skip=0; set -- \"$@\" \"$_a\"; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "        if [ \"$_eo\" -eq 0 ]; then\n" +
                "            case \"$_a\" in\n" +
                skipKeepCase +
                mapCases +
                "                -*) set -- \"$@\" \"$_a\"; continue ;;\n" +
                "            esac\n" +
                "        fi\n" +
                "        _op_i=$((_op_i + 1))\n" +
                (skipFirstOperand ? "        if [ \"$_op_i\" -eq 1 ]; then set -- \"$@\" \"$_a\"; continue; fi\n" : "") +
                "        set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "    done\n" +
                "    _hcwd=\"$(_nx_host_cwd)\"\n" +
                "    if [ -n \"$_hcwd\" ]; then\n" +
                "        _nx_call --no-stdin --quiet-unauth -w \"$_hcwd\" exec -- " + cmd + " \"$@\"\n" +
                "    else\n" +
                "        _nx_call --no-stdin --quiet-unauth exec -- " + cmd + " \"$@\"\n" +
                "    fi\n" +
                ")\n" +
                "_rc=$?\n" +
                "[ \"$_rc\" -eq 125 ] && exec $REAL_BIN \"$@\"\n" +
                "exit $_rc\n";
    }

    private static String getShizukuCpWrapperContent() {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (cp)\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_CP=\"$(_nx_find_real_bin cp)\"\n" +
                "[ -n \"$REAL_CP\" ] || { echo \"cp tidak ditemukan\" >&2; exit 127; }\n" +
                "REAL_TAR=\"$(_nx_find_real_bin tar)\"\n" +
                "if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ]; then\n" +
                "    exec $REAL_CP \"$@\"\n" +
                "fi\n" +
                "_has_sz=0; _has_loc=0; _eo=0; _op_cnt=0; _recursive=0; _dst=\"\"\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then\n" +
                "        case \"$_a\" in\n" +
                "            --recursive|--archive) _recursive=1; continue ;;\n" +
                "            -*[rRaA]*) _recursive=1; continue ;;\n" +
                "            -*) continue ;;\n" +
                "        esac\n" +
                "    fi\n" +
                "    _op_cnt=$((_op_cnt + 1))\n" +
                "    _dst=\"$_a\"\n" +
                "done\n" +
                "if [ \"$_op_cnt\" -lt 2 ]; then\n" +
                "    exec $REAL_CP \"$@\"\n" +
                "fi\n" +
                "_eo=0; _idx=0\n" +
                "for _a in \"$@\"; do\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -*) continue ;; esac; fi\n" +
                "    _idx=$((_idx + 1))\n" +
                "    if [ \"$_idx\" -eq \"$_op_cnt\" ]; then\n" +
                "        if _nx_needs_shizuku_write \"$_a\"; then _has_sz=1; else _has_loc=1; fi\n" +
                "    else\n" +
                "        if _nx_needs_shizuku_read \"$_a\"; then _has_sz=1; else _has_loc=1; fi\n" +
                "    fi\n" +
                "done\n" +
                "if [ \"$_has_sz\" -eq 0 ]; then\n" +
                "    exec $REAL_CP \"$@\"\n" +
                "fi\n" +
                "if [ \"$_has_loc\" -eq 0 ]; then\n" +
                "    (\n" +
                "        _argc=$#; _i=0; _eo=0\n" +
                "        while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "            _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "            if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; set -- \"$@\" \"--\"; continue; fi\n" +
                "            if [ \"$_eo\" -eq 0 ]; then\n" +
                "                case \"$_a\" in\n" +
                "                    --recursive) set -- \"$@\" \"-r\"; continue ;;\n" +
                "                    --archive) set -- \"$@\" \"-a\"; continue ;;\n" +
                "                    --force) set -- \"$@\" \"-f\"; continue ;;\n" +
                "                    --verbose) set -- \"$@\" \"-v\"; continue ;;\n" +
                "                    --preserve*) set -- \"$@\" \"-p\"; continue ;;\n" +
                "                    -*) set -- \"$@\" \"$_a\"; continue ;;\n" +
                "                esac\n" +
                "            fi\n" +
                "            set -- \"$@\" \"$(_nx_to_host_path \"$(_nx_norm_path \"$_a\")\")\"\n" +
                "        done\n" +
                "        _nx_call --no-stdin --quiet-unauth exec -- cp \"$@\"\n" +
                "    )\n" +
                "    _rc=$?\n" +
                "    [ \"$_rc\" -eq 125 ] && exec $REAL_CP \"$@\"\n" +
                "    exit $_rc\n" +
                "fi\n" +
                "# Cross-boundary copy (Linux <-> Shizuku) via streaming IPC\n" +
                "_dst_sz=0; _dst_is_dir=0\n" +
                "_dst_norm=\"$(_nx_norm_path \"$_dst\")\"\n" +
                "_dst_host=\"$(_nx_to_host_path \"$_dst_norm\")\"\n" +
                "if _nx_needs_shizuku_write \"$_dst\"; then\n" +
                "    _dst_sz=1\n" +
                "    _nx_call --no-stdin --quiet-unauth test-dir \"$_dst_host\" && _dst_is_dir=1\n" +
                "else\n" +
                "    [ -d \"$_dst\" ] && _dst_is_dir=1\n" +
                "fi\n" +
                "if [ \"$_op_cnt\" -gt 2 ] && [ \"$_dst_is_dir\" -eq 0 ]; then\n" +
                "    echo \"cp: target '$_dst' is not a directory\" >&2\n" +
                "    exit 1\n" +
                "fi\n" +
                "_eo=0; _idx=0; _fail=0\n" +
                "for _src in \"$@\"; do\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_src\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then case \"$_src\" in -*) continue ;; esac; fi\n" +
                "    _idx=$((_idx + 1))\n" +
                "    [ \"$_idx\" -ge \"$_op_cnt\" ] && break\n" +
                "    _src_norm=\"$(_nx_norm_path \"$_src\")\"\n" +
                "    _src_host=\"$(_nx_to_host_path \"$_src_norm\")\"\n" +
                "    _base=\"${_src_norm%/}\"; _base=\"${_base##*/}\"\n" +
                "    [ -z \"$_base\" ] && _base=\"copied\"\n" +
                "    _src_sz=0; _src_is_dir=0\n" +
                "    if _nx_needs_shizuku_read \"$_src\"; then\n" +
                "        _src_sz=1\n" +
                "        _nx_call --no-stdin --quiet-unauth test-dir \"$_src_host\" && _src_is_dir=1\n" +
                "    else\n" +
                "        [ -d \"$_src\" ] && _src_is_dir=1\n" +
                "    fi\n" +
                "    if [ \"$_src_is_dir\" -eq 1 ]; then\n" +
                "        if [ \"$_recursive\" -eq 0 ]; then\n" +
                "            echo \"cp: -r not specified; omitting directory '$_src'\" >&2\n" +
                "            _fail=1; continue\n" +
                "        fi\n" +
                "        [ -n \"$REAL_TAR\" ] || { echo \"cp: tar diperlukan untuk menyalin direktori lintas Shizuku\" >&2; _fail=1; continue; }\n" +
                "        if [ \"$_src_sz\" -eq 1 ] && [ \"$_dst_sz\" -eq 0 ]; then\n" +
                "            if [ \"$_dst_is_dir\" -eq 1 ]; then\n" +
                "                _sparent=\"${_src_host%/*}\"; [ -z \"$_sparent\" ] && _sparent=\"/\"\n" +
                "                _nx_call --no-stdin --quiet-unauth exec -- tar -C \"$_sparent\" -cf - \"$_base\" | $REAL_TAR -C \"$_dst\" -xf - || _fail=1\n" +
                "            else\n" +
                "                mkdir -p \"$_dst\" || { _fail=1; continue; }\n" +
                "                _nx_call --no-stdin --quiet-unauth exec -- tar -C \"$_src_host\" -cf - . | $REAL_TAR -C \"$_dst\" -xf - || _fail=1\n" +
                "            fi\n" +
                "        elif [ \"$_src_sz\" -eq 0 ] && [ \"$_dst_sz\" -eq 1 ]; then\n" +
                "            if [ \"$_dst_is_dir\" -eq 1 ]; then\n" +
                "                _sparent=\"${_src_norm%/*}\"; [ -z \"$_sparent\" ] && _sparent=\"/\"\n" +
                "                $REAL_TAR -C \"$_sparent\" -cf - \"$_base\" | _nx_call --quiet-unauth exec -- tar -C \"$_dst_host\" -xf - || _fail=1\n" +
                "            else\n" +
                "                _nx_call --no-stdin --quiet-unauth exec -- mkdir -p \"$_dst_host\" || { _fail=1; continue; }\n" +
                "                $REAL_TAR -C \"$_src_norm\" -cf - . | _nx_call --quiet-unauth exec -- tar -C \"$_dst_host\" -xf - || _fail=1\n" +
                "            fi\n" +
                "        else\n" +
                "            $REAL_CP -r -- \"$_src\" \"$_dst\" || _fail=1\n" +
                "        fi\n" +
                "    else\n" +
                "        if [ \"$_src_sz\" -eq 1 ] && [ \"$_dst_sz\" -eq 0 ]; then\n" +
                "            _out=\"$_dst\"\n" +
                "            [ \"$_dst_is_dir\" -eq 1 ] && _out=\"${_dst%/}/$_base\"\n" +
                "            _existed=0; [ -e \"$_out\" ] && _existed=1\n" +
                "            if ! _nx_call --no-stdin --quiet-unauth read \"$_src_host\" > \"$_out\"; then\n" +
                "                [ \"$_existed\" -eq 0 ] && rm -f \"$_out\" 2>/dev/null || true\n" +
                "                _fail=1\n" +
                "            fi\n" +
                "        elif [ \"$_src_sz\" -eq 0 ] && [ \"$_dst_sz\" -eq 1 ]; then\n" +
                "            _hout=\"$_dst_host\"\n" +
                "            [ \"$_dst_is_dir\" -eq 1 ] && _hout=\"${_dst_host%/}/$_base\"\n" +
                "            _nx_call --quiet-unauth write \"$_hout\" < \"$_src\" || _fail=1\n" +
                "        else\n" +
                "            $REAL_CP -- \"$_src\" \"$_dst\" || _fail=1\n" +
                "        fi\n" +
                "    fi\n" +
                "done\n" +
                "exit $_fail\n";
    }

    private static String getShizukuEditorWrapperContent(String editor) {
        return "#!/bin/sh\n" +
                "# Nuxora Shizuku Wrapper (" + editor + ")\n" +
                ". /usr/local/lib/nuxora_shizuku.sh\n" +
                "REAL_ED=\"$(_nx_find_real_bin " + editor + ")\"\n" +
                "[ -n \"$REAL_ED\" ] || { echo \"" + editor + " tidak ditemukan\" >&2; exit 127; }\n" +
                "if [ -z \"${NUXORA_SHIZUKU_PORT:-}\" ] || [ $# -eq 0 ]; then\n" +
                "    exec $REAL_ED \"$@\"\n" +
                "fi\n" +
                "_target=\"\"; _tidx=0; _eo=0; _cur=0; _sz_count=0\n" +
                "for _a in \"$@\"; do\n" +
                "    _cur=$((_cur + 1))\n" +
                "    if [ \"$_eo\" -eq 0 ] && [ \"$_a\" = \"--\" ]; then _eo=1; continue; fi\n" +
                "    if [ \"$_eo\" -eq 0 ]; then case \"$_a\" in -*|+/*) continue ;; esac; fi\n" +
                "    if _nx_needs_shizuku_write \"$_a\"; then\n" +
                "        _sz_count=$((_sz_count + 1))\n" +
                "        if [ \"$_sz_count\" -eq 1 ]; then _target=\"$_a\"; _tidx=$_cur; fi\n" +
                "    fi\n" +
                "done\n" +
                "if [ \"$_sz_count\" -ne 1 ]; then\n" +
                "    exec $REAL_ED \"$@\"\n" +
                "fi\n" +
                "_tnorm=\"$(_nx_norm_path \"$_target\")\"\n" +
                "_thost=\"$(_nx_to_host_path \"$_tnorm\")\"\n" +
                "_base=\"${_tnorm##*/}\"; [ -z \"$_base\" ] && _base=\"file\"\n" +
                "_tmp=\"/tmp/.nuxora_edit_$$_${_base}\"\n" +
                "trap 'rm -f \"$_tmp\" 2>/dev/null || true' EXIT INT TERM\n" +
                "_existed=0\n" +
                "if _nx_call --no-stdin --quiet-unauth read \"$_thost\" > \"$_tmp\" 2>/dev/null; then\n" +
                "    _existed=1\n" +
                "else\n" +
                "    _rc=$?\n" +
                "    if [ \"$_rc\" -eq 125 ]; then\n" +
                "        rm -f \"$_tmp\" 2>/dev/null || true\n" +
                "        trap - EXIT INT TERM\n" +
                "        exec $REAL_ED \"$@\"\n" +
                "    fi\n" +
                "    : > \"$_tmp\"\n" +
                "fi\n" +
                "_before=\"\"\n" +
                "if command -v cksum >/dev/null 2>&1; then _before=\"$(cksum \"$_tmp\" 2>/dev/null)\"; fi\n" +
                "_argc=$#; _i=0\n" +
                "while [ \"$_i\" -lt \"$_argc\" ]; do\n" +
                "    _i=$((_i + 1)); _a=\"$1\"; shift\n" +
                "    if [ \"$_i\" -eq \"$_tidx\" ]; then\n" +
                "        set -- \"$@\" \"$_tmp\"\n" +
                "    else\n" +
                "        set -- \"$@\" \"$_a\"\n" +
                "    fi\n" +
                "done\n" +
                "$REAL_ED \"$@\"\n" +
                "_ed_rc=$?\n" +
                "_after=\"\"\n" +
                "if command -v cksum >/dev/null 2>&1; then _after=\"$(cksum \"$_tmp\" 2>/dev/null)\"; fi\n" +
                "if [ \"$_before\" != \"$_after\" ] || { [ \"$_existed\" -eq 0 ] && [ -s \"$_tmp\" ]; }; then\n" +
                "    if ! _nx_call --quiet-unauth write \"$_thost\" < \"$_tmp\"; then\n" +
                "        echo \"[Nuxora Shizuku] Gagal menyimpan perubahan ke '$_target'.\" >&2\n" +
                "        _ed_rc=1\n" +
                "    fi\n" +
                "fi\n" +
                "rm -f \"$_tmp\" 2>/dev/null || true\n" +
                "trap - EXIT INT TERM\n" +
                "exit $_ed_rc\n";
    }

    /**
     * Prepares helper scripts and welcome profile inside the distro
     */
    public static void setupExtrasScript(File rootfsDir, boolean enableFirstRun) {
        setupPackageManagerFixes(rootfsDir);
        setupProtectedRm(rootfsDir);
        setupSudoWrapper(rootfsDir);

        File binDir = new File(rootfsDir, "usr/local/bin");
        if (!binDir.exists()) {
            binDir.mkdirs();
        }

        // Script to easily install essential packages (nano, curl, wget, bash, sudo, ca-certificates) across all distros
        File extrasScript = new File(binDir, "install-extras");
        String content = "#!/bin/sh\n" +
                "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH\n" +
                "echo \"[Nuxora] Memeriksa koneksi & memasang paket penting (extras)...\"\n" +
                "INSTALL_OK=0\n" +
                "if command -v apk >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi Alpine Linux (APK)...\"\n" +
                "    apk update && (apk add --no-cache --no-chown bash nano curl wget ca-certificates sudo || apk add --no-cache bash nano curl wget ca-certificates sudo) && INSTALL_OK=1\n" +
                "elif command -v apt-get >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi Debian/Ubuntu/Kali/Parrot (APT)...\"\n" +
                "    export DEBIAN_FRONTEND=noninteractive\n" +
                "    apt-get update -y && apt-get install -y --no-install-recommends -o Dpkg::Options::=\"--force-unsafe-io\" -o Dpkg::Options::=\"--force-bad-path\" nano curl wget sudo ca-certificates && INSTALL_OK=1\n" +
                "elif command -v pacman >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi Arch Linux (Pacman)...\"\n" +
                "    if [ ! -d /etc/pacman.d/gnupg/private-keys-v1.d ]; then\n" +
                "        echo \"[Nuxora] Menyiapkan pacman keyring...\"\n" +
                "        pacman-key --init 2>/dev/null || true\n" +
                "        pacman-key --populate 2>/dev/null || true\n" +
                "    fi\n" +
                "    pacman -Sy --noconfirm --needed nano curl wget sudo ca-certificates && INSTALL_OK=1\n" +
                "elif command -v zypper >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi openSUSE (Zypper)...\"\n" +
                "    zypper --non-interactive --gpg-auto-import-keys refresh || true\n" +
                "    (zypper --non-interactive --gpg-auto-import-keys install -y --no-recommends nano curl wget sudo ca-certificates-mozilla || zypper --non-interactive --gpg-auto-import-keys install -y --no-recommends nano curl wget sudo ca-certificates) && INSTALL_OK=1\n" +
                "elif command -v xbps-install >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi Void Linux (XBPS)...\"\n" +
                "    xbps-install -Sy -y xbps || true\n" +
                "    xbps-install -y nano curl wget sudo ca-certificates && INSTALL_OK=1\n" +
                "elif command -v dnf >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi Fedora/CentOS Stream (DNF)...\"\n" +
                "    dnf install -y --setopt=install_weak_deps=False nano curl wget sudo ca-certificates && INSTALL_OK=1\n" +
                "elif command -v microdnf >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi Minimal Fedora/CentOS (microdnf)...\"\n" +
                "    microdnf install -y nano curl wget sudo ca-certificates && INSTALL_OK=1\n" +
                "elif command -v yum >/dev/null 2>&1; then\n" +
                "    echo \"[Nuxora] Terdeteksi CentOS/RHEL (YUM)...\"\n" +
                "    yum install -y nano curl wget sudo ca-certificates && INSTALL_OK=1\n" +
                "fi\n" +
                "if [ \"$INSTALL_OK\" -eq 1 ]; then\n" +
                "    echo \"[Nuxora] Paket penting (nano, curl, bash, sudo) selesai disiapkan!\"\n" +
                "    touch /etc/.nuxora_extras_installed 2>/dev/null || true\n" +
                "    rm -f /root/install-extras.sh 2>/dev/null || true\n" +
                "    exit 0\n" +
                "else\n" +
                "    echo \"[Nuxora] Gagal memasang paket penting. Periksa koneksi internet lalu jalankan ulang ~/install-extras.sh\" >&2\n" +
                "    exit 1\n" +
                "fi\n";

        try (FileOutputStream fos = new FileOutputStream(extrasScript)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}
        extrasScript.setExecutable(true, false);

        // Alpine apk wrapper to always bypass chown failures
        File apkBinary = new File(rootfsDir, "sbin/apk");
        if (apkBinary.exists()) {
            File apkWrapper = new File(binDir, "apk");
            String apkWrapperContent = "#!/bin/sh\n" +
                    "# Nuxora APK wrapper for Alpine PRoot compatibility\n" +
                    "has_action=0\n" +
                    "has_no_chown=0\n" +
                    "for arg in \"$@\"; do\n" +
                    "    case \"$arg\" in\n" +
                    "        add|del|upgrade|fix) has_action=1 ;;\n" +
                    "        --no-chown) has_no_chown=1 ;;\n" +
                    "    esac\n" +
                    "done\n" +
                    "if [ \"$has_action\" -eq 1 ] && [ \"$has_no_chown\" -eq 0 ]; then\n" +
                    "    exec /sbin/apk --no-chown \"$@\"\n" +
                    "else\n" +
                    "    exec /sbin/apk \"$@\"\n" +
                    "fi\n";
            try (FileOutputStream fos = new FileOutputStream(apkWrapper)) {
                fos.write(apkWrapperContent.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {}
            apkWrapper.setExecutable(true, false);
        }

        // Only create /root/install-extras.sh if extras have NOT been installed yet
        File rootDir = new File(rootfsDir, "root");
        if (!rootDir.exists()) rootDir.mkdirs();
        File extrasMarker = new File(rootfsDir, "etc/.nuxora_extras_installed");
        File rootExtras = new File(rootDir, "install-extras.sh");
        if (extrasMarker.exists()) {
            if (rootExtras.exists()) {
                rootExtras.delete();
            }
        } else {
            try (FileOutputStream fos = new FileOutputStream(rootExtras)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {}
            rootExtras.setExecutable(true, false);
        }

        // Create /etc/profile.d/00-linuxdroid.sh for prompt and welcome banner
        File profileD = new File(rootfsDir, "etc/profile.d");
        if (!profileD.exists()) {
            profileD.mkdirs();
        }
        File linuxdroidProfile = new File(profileD, "00-linuxdroid.sh");
        StringBuilder sb = new StringBuilder();
        sb.append("# Nuxora Shell Environment\n");
        sb.append("export TERM=xterm-256color\n");
        sb.append("export LANG=C.UTF-8\n");
        sb.append("export PYTHONPATH=/usr/local/lib/nuxora_python:$PYTHONPATH\n");
        sb.append("if [ -n \"$BASH_VERSION\" ]; then\n");
        sb.append("    if [ \"$(id -u 2>/dev/null)\" = \"0\" ]; then\n");
        sb.append("        [ -z \"$HOME\" ] && export HOME=/root\n");
        sb.append("        export USER=root\n");
        sb.append("        export LOGNAME=root\n");
        sb.append("        export PS1='\\[\\033[01;32m\\]\\u@\\h\\[\\033[00m\\]:\\[\\033[01;34m\\]\\w\\[\\033[00m\\]# '\n");
        sb.append("    else\n");
        sb.append("        if [ -z \"$HOME\" ]; then\n");
        sb.append("            export HOME=\"/home/$(id -un 2>/dev/null || echo user)\"\n");
        sb.append("        fi\n");
        sb.append("        export PS1='\\[\\033[01;32m\\]\\u@\\h\\[\\033[00m\\]:\\[\\033[01;34m\\]\\w\\[\\033[00m\\]$ '\n");
        sb.append("    fi\n");
        sb.append("else\n");
        sb.append("    _HNAME=\"$(cat /etc/hostname 2>/dev/null || echo localhost)\"\n");
        sb.append("    _UNAME=\"$(id -un 2>/dev/null || echo root)\"\n");
        sb.append("    if [ \"$(id -u 2>/dev/null)\" = \"0\" ]; then\n");
        sb.append("        [ -z \"$HOME\" ] && export HOME=/root\n");
        sb.append("        export USER=root\n");
        sb.append("        export LOGNAME=root\n");
        sb.append("        export PS1=\"${_UNAME}@${_HNAME}:# \"\n");
        sb.append("    else\n");
        sb.append("        [ -z \"$HOME\" ] && export HOME=\"/home/${_UNAME}\"\n");
        sb.append("        export PS1=\"${_UNAME}@${_HNAME}:$ \"\n");
        sb.append("    fi\n");
        sb.append("fi\n");

        if (enableFirstRun) {
            sb.append("if [ -f /root/.first_run ]; then\n");
            sb.append("    rm -f /root/.first_run\n");
            sb.append("    echo \"=====================================================\"\n");
            sb.append("    echo \"  Selamat Datang di Linux (Nuxora)!\"\n");
            sb.append("    echo \"  Distro siap digunakan dengan hak akses ROOT.\"\n");
            sb.append("    echo \"=====================================================\"\n");
            sb.append("fi\n");
        }

        try (FileOutputStream fos = new FileOutputStream(linuxdroidProfile)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {}

        if (enableFirstRun) {
            File firstRunFile = new File(rootfsDir, "root/.first_run");
            try {
                firstRunFile.createNewFile();
            } catch (IOException ignored) {}
        }
    }

    /**
     * Generate PRoot startup bash script with nativeLibraryDir support
     */
    public static File createProotLaunchScript(PRootManager prootManager, File rootfsDir, InstalledDistro distro) throws IOException {
        setupPackageManagerFixes(rootfsDir);
        setupExtrasScript(rootfsDir, false);
        setupProtectedRm(rootfsDir);
        setupSudoWrapper(rootfsDir);
        setupShizukuIntegration(rootfsDir, prootManager.getShizukuClientExecutable());
        setSdcardDeleteBypass(rootfsDir, distro.isBypassSdcardProtection(), distro.getBypassLastActivityAt());
        setAllowedSdcardFolders(rootfsDir, distro.getAllowedSdcardFolders());
        int shizukuBridgePort = -1;
        String shizukuBridgeToken = "";
        try {
            ShizukuBridgeServer bridge = ShizukuBridgeServer.getInstance();
            bridge.ensureStarted();
            shizukuBridgePort = bridge.getPort();
            shizukuBridgeToken = bridge.getToken();
        } catch (IOException ignored) {}
        File internalBinDir = prootManager.getBinDir();
        File script = new File(internalBinDir, "start_" + distro.getId() + ".sh");

        File prootExe = prootManager.getProotExecutable();
        File loaderExe = prootManager.getLoaderExecutable();
        String libPath = prootManager.getLibraryPath();

        android.content.Context context = prootManager.getContext();
        boolean mountSdcard = distro.isMountSdcard();

        // Ensure mount point directories always exist inside rootfs
        File fsSdcard = new File(rootfsDir, "sdcard");
        if (!fsSdcard.exists()) fsSdcard.mkdirs();
        File fsMntSdcard = new File(rootfsDir, "mnt/sdcard");
        if (!fsMntSdcard.exists()) fsMntSdcard.mkdirs();
        File fsStorage = new File(rootfsDir, "storage");
        if (!fsStorage.exists()) fsStorage.mkdirs();

        File rootDir = new File(rootfsDir, "root");
        if (!rootDir.exists()) {
            rootDir.mkdirs();
        }
        File rootSdcard = new File(rootDir, "sdcard");
        if (mountSdcard) {
            try {
                DeviceUtils.createSymbolicLink(rootSdcard, "/sdcard");
            } catch (Exception ignored) {}
        } else {
            try {
                if (rootSdcard.exists() || DeviceUtils.isSymbolicLink(rootSdcard)) {
                    rootSdcard.delete();
                }
            } catch (Exception ignored) {}
        }

        // Also ensure all /home/* directories have the sdcard symlink if mountSdcard is true
        File homeDir = new File(rootfsDir, "home");
        if (homeDir.exists() && homeDir.isDirectory()) {
            File[] userDirs = homeDir.listFiles();
            if (userDirs != null) {
                for (File uDir : userDirs) {
                    if (uDir.isDirectory()) {
                        File uSdcard = new File(uDir, "sdcard");
                        try {
                            if (mountSdcard) {
                                DeviceUtils.createSymbolicLink(uSdcard, "/sdcard");
                            } else if (uSdcard.exists() || DeviceUtils.isSymbolicLink(uSdcard)) {
                                uSdcard.delete();
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }
        }

        File hostTmpDir = new File(internalBinDir.getParentFile(), "tmp");
        if (!hostTmpDir.exists()) hostTmpDir.mkdirs();

        StringBuilder sb = new StringBuilder();
        sb.append("#!/system/bin/sh\n");
        sb.append("export PATH=\"/system/bin:/system/xbin:$PATH\"\n");
        sb.append("unset LD_PRELOAD\n");
        sb.append("export PROOT_NO_SECCOMP=1\n");
        sb.append("export PROOT_IGNORE_MISSING_BINDINGS=1\n");
        sb.append("PROOT=\"").append(prootExe.getAbsolutePath()).append("\"\n");
        sb.append("LOADER=\"").append(loaderExe.getAbsolutePath()).append("\"\n");
        sb.append("ROOTFS=\"").append(rootfsDir.getAbsolutePath()).append("\"\n");
        sb.append("HOST_TMP=\"").append(hostTmpDir.getAbsolutePath()).append("\"\n");

        sb.append("export LD_LIBRARY_PATH=\"").append(libPath).append(":$LD_LIBRARY_PATH\"\n");
        sb.append("export PROOT_LOADER=\"$LOADER\"\n");
        sb.append("export PROOT_TMP_DIR=\"$HOST_TMP\"\n");
        sb.append("export PROOT_L2S_DIR=\"$ROOTFS/.l2s\"\n");

        sb.append("mkdir -p \"$HOST_TMP\" \"$HOST_TMP/shm\" \"$HOST_TMP/.empty_selinux\"\n");
        sb.append("chmod 777 \"$HOST_TMP\" \"$HOST_TMP/shm\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/tmp\"\n");
        sb.append("mkdir -p \"$ROOTFS/.l2s\"\n");
        sb.append("mkdir -p \"$ROOTFS/sys/fs/selinux\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/dev/pts\" \"$ROOTFS/dev/shm\" \"$ROOTFS/dev/fd\" 2>/dev/null\n");
        sb.append("chmod 1777 \"$ROOTFS/tmp\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/root\" 2>/dev/null\n");

        sb.append("mkdir -p \"$ROOTFS/sdcard\" \"$ROOTFS/mnt/sdcard\" \"$ROOTFS/storage\" 2>/dev/null\n");

        sb.append("# Clear any stale package manager locks\n");
        sb.append("rm -f \"$ROOTFS/var/lib/dpkg/lock\"* 2>/dev/null\n");
        sb.append("rm -f \"$ROOTFS/var/lib/apt/lists/lock\"* 2>/dev/null\n");
        sb.append("rm -f \"$ROOTFS/var/cache/apt/archives/lock\"* 2>/dev/null\n");

        sb.append("if [ ! -x \"$PROOT\" ]; then\n");
        sb.append("    chmod 755 \"$PROOT\" 2>/dev/null\n");
        sb.append("fi\n");
        sb.append("if [ -f \"$LOADER\" ] && [ ! -x \"$LOADER\" ]; then\n");
        sb.append("    chmod 755 \"$LOADER\" 2>/dev/null\n");
        sb.append("fi\n");

        // Shell detection (e.g. Alpine has /bin/sh, Ubuntu has /bin/bash)
        sb.append("TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("if [ -x \"$ROOTFS/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/sh\"\n");
        sb.append("fi\n");

        String defaultUser = sanitizeUsername(distro.getDefaultUser());

        sb.append("DEFAULT_USER=\"").append(defaultUser).append("\"\n");
        sb.append("LOGIN_USER=\"root\"\n");
        sb.append("LOGIN_HOME=\"/root\"\n");
        sb.append("CHANGE_ID_ARG=\"-0\"\n");
        sb.append("\n");
        sb.append("if [ -n \"$DEFAULT_USER\" ] && [ \"$DEFAULT_USER\" != \"root\" ] && [ -f \"$ROOTFS/etc/passwd\" ]; then\n");
        sb.append("    USER_LINE=$(grep \"^$DEFAULT_USER:\" \"$ROOTFS/etc/passwd\" 2>/dev/null)\n");
        sb.append("    if [ -n \"$USER_LINE\" ]; then\n");
        sb.append("        LOGIN_USER=\"$DEFAULT_USER\"\n");
        sb.append("        LOGIN_UID=$(echo \"$USER_LINE\" | cut -d: -f3)\n");
        sb.append("        LOGIN_GID=$(echo \"$USER_LINE\" | cut -d: -f4)\n");
        sb.append("        DETECTED_HOME=$(echo \"$USER_LINE\" | cut -d: -f6)\n");
        sb.append("        DETECTED_SHELL=$(echo \"$USER_LINE\" | cut -d: -f7)\n");
        sb.append("        if [ -n \"$DETECTED_HOME\" ]; then\n");
        sb.append("            LOGIN_HOME=\"$DETECTED_HOME\"\n");
        sb.append("        else\n");
        sb.append("            LOGIN_HOME=\"/home/$LOGIN_USER\"\n");
        sb.append("        fi\n");
        sb.append("        if [ -n \"$DETECTED_SHELL\" ] && [ -x \"$ROOTFS$DETECTED_SHELL\" ]; then\n");
        sb.append("            TARGET_SHELL=\"$DETECTED_SHELL\"\n");
        sb.append("        fi\n");
        sb.append("        if [ -n \"$LOGIN_UID\" ] && [ -n \"$LOGIN_GID\" ]; then\n");
        sb.append("            CHANGE_ID_ARG=\"--change-id=$LOGIN_UID:$LOGIN_GID\"\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("fi\n");
        sb.append("mkdir -p \"$ROOTFS$LOGIN_HOME\" 2>/dev/null\n");
        sb.append("chmod 755 \"$ROOTFS$LOGIN_HOME\" 2>/dev/null\n");
        if (mountSdcard) {
            sb.append("rm -f \"$ROOTFS/root/sdcard\" 2>/dev/null\n");
            sb.append("ln -sf /sdcard \"$ROOTFS/root/sdcard\" 2>/dev/null\n");
            sb.append("if [ -n \"$LOGIN_HOME\" ] && [ \"$LOGIN_HOME\" != \"/root\" ]; then\n");
            sb.append("    mkdir -p \"$ROOTFS$LOGIN_HOME\" 2>/dev/null\n");
            sb.append("    rm -f \"$ROOTFS$LOGIN_HOME/sdcard\" 2>/dev/null\n");
            sb.append("    ln -sf /sdcard \"$ROOTFS$LOGIN_HOME/sdcard\" 2>/dev/null\n");
            sb.append("fi\n");
        } else {
            sb.append("rm -f \"$ROOTFS/root/sdcard\" 2>/dev/null\n");
            sb.append("if [ -n \"$LOGIN_HOME\" ] && [ \"$LOGIN_HOME\" != \"/root\" ]; then\n");
            sb.append("    rm -f \"$ROOTFS$LOGIN_HOME/sdcard\" 2>/dev/null\n");
            sb.append("fi\n");
        }

        sb.append("BIND_ARGS=\"\"\n");
        sb.append("[ -d \"/sys/fs/selinux\" ] || BIND_ARGS=\"$BIND_ARGS -b $HOST_TMP/.empty_selinux:/sys/fs/selinux\"\n");
        sb.append("[ -e \"/proc/self/fd\" ] && BIND_ARGS=\"$BIND_ARGS -b /proc/self/fd:/dev/fd\"\n");

        if (mountSdcard) {
            sb.append("STORAGE_BINDS=\"\"\n");
            sb.append("[ -d \"/storage\" ] && STORAGE_BINDS=\"$STORAGE_BINDS -b /storage\"\n");
            sb.append("if [ -d \"/storage/emulated/0\" ]; then\n");
            sb.append("    STORAGE_BINDS=\"$STORAGE_BINDS -b /storage/emulated/0:/sdcard -b /storage/emulated/0:/mnt/sdcard\"\n");
            sb.append("elif [ -d \"/sdcard\" ]; then\n");
            sb.append("    STORAGE_BINDS=\"$STORAGE_BINDS -b /sdcard:/sdcard -b /sdcard:/mnt/sdcard\"\n");
            sb.append("elif [ -d \"/storage/self/primary\" ]; then\n");
            sb.append("    STORAGE_BINDS=\"$STORAGE_BINDS -b /storage/self/primary:/sdcard -b /storage/self/primary:/mnt/sdcard\"\n");
            sb.append("fi\n");
        }

        sb.append("ENV_BIN=\"\"\n");
        sb.append("if [ -e \"$ROOTFS/usr/bin/env\" ] || [ -L \"$ROOTFS/usr/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/usr/bin/env\"\n");
        sb.append("elif [ -e \"$ROOTFS/bin/env\" ] || [ -L \"$ROOTFS/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/bin/env\"\n");
        sb.append("fi\n");

        sb.append("EXTRA_PROOT_OPTS=\"--sysvipc -L --kernel-release=6.1.0-Nuxora --fix-selinux-xattr\"\n");
        sb.append("if ! \"$PROOT\" --kill-on-exit --link2symlink $EXTRA_PROOT_OPTS $CHANGE_ID_ARG -r \"$ROOTFS\" -b /dev -b /proc -b /sys -w / \"$TARGET_SHELL\" -c \"exit 0\" >/dev/null 2>&1; then\n");
        sb.append("    if \"$PROOT\" --kill-on-exit --link2symlink $CHANGE_ID_ARG -r \"$ROOTFS\" -b /dev -b /proc -b /sys -w / \"$TARGET_SHELL\" -c \"exit 0\" >/dev/null 2>&1; then\n");
        sb.append("        EXTRA_PROOT_OPTS=\"\"\n");
        sb.append("    else\n");
        sb.append("        unset PROOT_NO_SECCOMP\n");
        sb.append("        if \"$PROOT\" --kill-on-exit --link2symlink $EXTRA_PROOT_OPTS $CHANGE_ID_ARG -r \"$ROOTFS\" -b /dev -b /proc -b /sys -w / \"$TARGET_SHELL\" -c \"exit 0\" >/dev/null 2>&1; then\n");
        sb.append("            :\n");
        sb.append("        else\n");
        sb.append("            EXTRA_PROOT_OPTS=\"\"\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("fi\n");

        sb.append("if [ -n \"$ENV_BIN\" ]; then\n");
        sb.append("    exec \"$PROOT\" \\\n");
        sb.append("      --kill-on-exit \\\n");
        sb.append("      --link2symlink \\\n");
        sb.append("      $EXTRA_PROOT_OPTS \\\n");
        sb.append("      $CHANGE_ID_ARG \\\n");
        sb.append("      -r \"$ROOTFS\" \\\n");
        sb.append("      -b /dev \\\n");
        sb.append("      -b /proc \\\n");
        sb.append("      -b /sys \\\n");
        sb.append("      $BIND_ARGS \\\n");
        if (mountSdcard) {
            sb.append("      $STORAGE_BINDS \\\n");
        }
        sb.append("      -b /dev/urandom:/dev/random \\\n");
        sb.append("      -b \"$HOST_TMP/shm:/dev/shm\" \\\n");
        sb.append("      -w \"$LOGIN_HOME\" \\\n");
        sb.append("      \"$ENV_BIN\" -i \\\n");
        sb.append("      HOME=\"$LOGIN_HOME\" \\\n");
        sb.append("      USER=\"$LOGIN_USER\" \\\n");
        sb.append("      LOGNAME=\"$LOGIN_USER\" \\\n");
        sb.append("      SHELL=\"$TARGET_SHELL\" \\\n");
        sb.append("      PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \\\n");
        sb.append("      PYTHONPATH=/usr/local/lib/nuxora_python \\\n");
        if (shizukuBridgePort > 0 && shizukuBridgeToken != null && !shizukuBridgeToken.isEmpty()) {
            sb.append("      NUXORA_SHIZUKU_PORT=\"").append(shizukuBridgePort).append("\" \\\n");
            sb.append("      NUXORA_SHIZUKU_TOKEN=\"").append(shizukuBridgeToken).append("\" \\\n");
        }
        sb.append("      TERM=xterm-256color \\\n");
        sb.append("      LANG=C.UTF-8 \\\n");
        sb.append("      \"$TARGET_SHELL\" -l\n");
        sb.append("else\n");
        sb.append("    export HOME=\"$LOGIN_HOME\" USER=\"$LOGIN_USER\" LOGNAME=\"$LOGIN_USER\" SHELL=\"$TARGET_SHELL\"\n");
        sb.append("    export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\n");
        sb.append("    export PYTHONPATH=/usr/local/lib/nuxora_python TERM=xterm-256color LANG=C.UTF-8\n");
        if (shizukuBridgePort > 0 && shizukuBridgeToken != null && !shizukuBridgeToken.isEmpty()) {
            sb.append("    export NUXORA_SHIZUKU_PORT=\"").append(shizukuBridgePort).append("\" NUXORA_SHIZUKU_TOKEN=\"").append(shizukuBridgeToken).append("\"\n");
        }
        sb.append("    exec \"$PROOT\" \\\n");
        sb.append("      --kill-on-exit \\\n");
        sb.append("      --link2symlink \\\n");
        sb.append("      $EXTRA_PROOT_OPTS \\\n");
        sb.append("      $CHANGE_ID_ARG \\\n");
        sb.append("      -r \"$ROOTFS\" \\\n");
        sb.append("      -b /dev \\\n");
        sb.append("      -b /proc \\\n");
        sb.append("      -b /sys \\\n");
        sb.append("      $BIND_ARGS \\\n");
        if (mountSdcard) {
            sb.append("      $STORAGE_BINDS \\\n");
        }
        sb.append("      -b /dev/urandom:/dev/random \\\n");
        sb.append("      -b \"$HOST_TMP/shm:/dev/shm\" \\\n");
        sb.append("      -w \"$LOGIN_HOME\" \\\n");
        sb.append("      \"$TARGET_SHELL\" -l\n");
        sb.append("fi\n");

        try (FileOutputStream fos = new FileOutputStream(script)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        script.setExecutable(true, false);
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "755", script.getAbsolutePath()}).waitFor();
        } catch (Exception ignored) {}
        return script;
    }

    /**
     * Generate Chroot (Root mode) startup bash script with robust mounts
     */
    public static File createChrootLaunchScript(File internalBinDir, File rootfsDir, InstalledDistro distro) throws IOException {
        setupPackageManagerFixes(rootfsDir);
        setupExtrasScript(rootfsDir, false);
        setupProtectedRm(rootfsDir);
        setupSudoWrapper(rootfsDir);
        setSdcardDeleteBypass(rootfsDir, distro.isBypassSdcardProtection(), distro.getBypassLastActivityAt());
        setAllowedSdcardFolders(rootfsDir, distro.getAllowedSdcardFolders());
        File script = new File(internalBinDir, "start_root_" + distro.getId() + ".sh");

        StringBuilder sb = new StringBuilder();
        sb.append("#!/system/bin/sh\n");
        sb.append("ROOTFS=\"").append(rootfsDir.getAbsolutePath()).append("\"\n");

        sb.append("# Clear any stale package manager locks\n");
        sb.append("rm -f \"$ROOTFS/var/lib/dpkg/lock\"* 2>/dev/null\n");
        sb.append("rm -f \"$ROOTFS/var/lib/apt/lists/lock\"* 2>/dev/null\n");
        sb.append("rm -f \"$ROOTFS/var/cache/apt/archives/lock\"* 2>/dev/null\n");

        sb.append("# Robust mount checks using /proc/mounts\n");
        sb.append("grep -F \"$ROOTFS/proc\" /proc/mounts >/dev/null 2>&1 || mount -t proc proc \"$ROOTFS/proc\"\n");
        sb.append("grep -F \"$ROOTFS/sys\" /proc/mounts >/dev/null 2>&1 || mount -t sysfs sys \"$ROOTFS/sys\"\n");
        sb.append("grep -F \"$ROOTFS/dev\" /proc/mounts >/dev/null 2>&1 || mount -o bind /dev \"$ROOTFS/dev\"\n");
        sb.append("mkdir -p \"$ROOTFS/dev/pts\"\n");
        sb.append("grep -F \"$ROOTFS/dev/pts\" /proc/mounts >/dev/null 2>&1 || mount -t devpts devpts \"$ROOTFS/dev/pts\"\n");

        sb.append("mkdir -p \"$ROOTFS/root\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/sdcard\" \"$ROOTFS/mnt/sdcard\" \"$ROOTFS/storage\" 2>/dev/null\n");

        sb.append("mkdir -p \"$ROOTFS/tmp\"\n");
        sb.append("chmod 1777 \"$ROOTFS/tmp\" 2>/dev/null\n");

        sb.append("TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("if [ -x \"$ROOTFS/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/sh\"\n");
        sb.append("fi\n");

        String chrootUser = sanitizeUsername(distro.getDefaultUser());

        sb.append("DEFAULT_USER=\"").append(chrootUser).append("\"\n");
        sb.append("LOGIN_USER=\"root\"\n");
        sb.append("LOGIN_HOME=\"/root\"\n");
        sb.append("\n");
        sb.append("if [ -n \"$DEFAULT_USER\" ] && [ \"$DEFAULT_USER\" != \"root\" ] && [ -f \"$ROOTFS/etc/passwd\" ]; then\n");
        sb.append("    USER_LINE=$(grep \"^$DEFAULT_USER:\" \"$ROOTFS/etc/passwd\" 2>/dev/null)\n");
        sb.append("    if [ -n \"$USER_LINE\" ]; then\n");
        sb.append("        LOGIN_USER=\"$DEFAULT_USER\"\n");
        sb.append("        DETECTED_HOME=$(echo \"$USER_LINE\" | cut -d: -f6)\n");
        sb.append("        DETECTED_SHELL=$(echo \"$USER_LINE\" | cut -d: -f7)\n");
        sb.append("        if [ -n \"$DETECTED_HOME\" ]; then\n");
        sb.append("            LOGIN_HOME=\"$DETECTED_HOME\"\n");
        sb.append("        else\n");
        sb.append("            LOGIN_HOME=\"/home/$LOGIN_USER\"\n");
        sb.append("        fi\n");
        sb.append("        if [ -n \"$DETECTED_SHELL\" ] && [ -x \"$ROOTFS$DETECTED_SHELL\" ]; then\n");
        sb.append("            TARGET_SHELL=\"$DETECTED_SHELL\"\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("fi\n");
        sb.append("mkdir -p \"$ROOTFS$LOGIN_HOME\" 2>/dev/null\n");
        sb.append("chmod 755 \"$ROOTFS$LOGIN_HOME\" 2>/dev/null\n");
        if (distro.isMountSdcard()) {
            sb.append("rm -f \"$ROOTFS/root/sdcard\" 2>/dev/null\n");
            sb.append("ln -sf /sdcard \"$ROOTFS/root/sdcard\" 2>/dev/null\n");
            sb.append("if [ -n \"$LOGIN_HOME\" ] && [ \"$LOGIN_HOME\" != \"/root\" ]; then\n");
            sb.append("    mkdir -p \"$ROOTFS$LOGIN_HOME\" 2>/dev/null\n");
            sb.append("    rm -f \"$ROOTFS$LOGIN_HOME/sdcard\" 2>/dev/null\n");
            sb.append("    ln -sf /sdcard \"$ROOTFS$LOGIN_HOME/sdcard\" 2>/dev/null\n");
            sb.append("fi\n");
            sb.append("grep -F \"$ROOTFS/sdcard\" /proc/mounts >/dev/null 2>&1 || mount -o bind /storage/emulated/0 \"$ROOTFS/sdcard\" 2>/dev/null || mount -o bind /sdcard \"$ROOTFS/sdcard\" 2>/dev/null\n");
            sb.append("grep -F \"$ROOTFS/storage\" /proc/mounts >/dev/null 2>&1 || mount -o bind /storage \"$ROOTFS/storage\" 2>/dev/null\n");
            if (!distro.isBypassSdcardProtection()) {
                sb.append("# Kernel-level Read-Only enforcement on /sdcard & /storage (impossible to delete by any method)\n");
                sb.append("mount -o remount,ro,bind \"$ROOTFS/sdcard\" 2>/dev/null || true\n");
                sb.append("mount -o remount,ro,bind \"$ROOTFS/storage\" 2>/dev/null || true\n");
                String allowedRaw = distro.getAllowedSdcardFolders();
                if (allowedRaw != null && !allowedRaw.trim().isEmpty()) {
                    for (String line : allowedRaw.split("\\r?\\n")) {
                        String norm = normalizeAllowedSdcardRelativePath(line);
                        if (!norm.isEmpty()) {
                            String safeNorm = norm.replace("\"", "").replace("'", "").replace("$", "").replace("`", "");
                            sb.append("if [ -d \"/storage/emulated/0/").append(safeNorm).append("\" ]; then\n");
                            sb.append("    mount -o bind \"/storage/emulated/0/").append(safeNorm).append("\" \"$ROOTFS/sdcard/").append(safeNorm).append("\" 2>/dev/null || true\n");
                            sb.append("    mount -o remount,rw,bind \"$ROOTFS/sdcard/").append(safeNorm).append("\" 2>/dev/null || true\n");
                            sb.append("fi\n");
                        }
                    }
                }
            }
        } else {
            sb.append("rm -f \"$ROOTFS/root/sdcard\" 2>/dev/null\n");
            sb.append("if [ -n \"$LOGIN_HOME\" ] && [ \"$LOGIN_HOME\" != \"/root\" ]; then\n");
            sb.append("    rm -f \"$ROOTFS$LOGIN_HOME/sdcard\" 2>/dev/null\n");
            sb.append("fi\n");
        }

        sb.append("ENV_BIN=\"\"\n");
        sb.append("if [ -e \"$ROOTFS/usr/bin/env\" ] || [ -L \"$ROOTFS/usr/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/usr/bin/env\"\n");
        sb.append("elif [ -e \"$ROOTFS/bin/env\" ] || [ -L \"$ROOTFS/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/bin/env\"\n");
        sb.append("fi\n");
        sb.append("if [ -n \"$ENV_BIN\" ]; then\n");
        sb.append("    chroot \"$ROOTFS\" \"$ENV_BIN\" -i \\\n");
        sb.append("      HOME=\"$LOGIN_HOME\" \\\n");
        sb.append("      USER=\"$LOGIN_USER\" \\\n");
        sb.append("      LOGNAME=\"$LOGIN_USER\" \\\n");
        sb.append("      SHELL=\"$TARGET_SHELL\" \\\n");
        sb.append("      PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \\\n");
        sb.append("      PYTHONPATH=/usr/local/lib/nuxora_python \\\n");
        sb.append("      TERM=xterm-256color \\\n");
        sb.append("      LANG=C.UTF-8 \\\n");
        sb.append("      \"$TARGET_SHELL\" -l\n");
        sb.append("else\n");
        sb.append("    HOME=\"$LOGIN_HOME\" USER=\"$LOGIN_USER\" LOGNAME=\"$LOGIN_USER\" SHELL=\"$TARGET_SHELL\" \\\n");
        sb.append("    PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \\\n");
        sb.append("    PYTHONPATH=/usr/local/lib/nuxora_python TERM=xterm-256color LANG=C.UTF-8 \\\n");
        sb.append("    chroot \"$ROOTFS\" \"$TARGET_SHELL\" -l\n");
        sb.append("fi\n");
        sb.append("EXIT_CODE=$?\n");
        sb.append("for _mp in $(awk -v p=\"$ROOTFS/sdcard/\" 'index($2, p) == 1 { print $2 }' /proc/mounts 2>/dev/null | sort -r); do\n");
        sb.append("    umount -l \"$_mp\" 2>/dev/null\n");
        sb.append("done\n");
        sb.append("umount -l \"$ROOTFS/storage\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/sdcard\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/dev/pts\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/dev\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/sys\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/proc\" 2>/dev/null\n");
        sb.append("exit $EXIT_CODE\n");

        try (FileOutputStream fos = new FileOutputStream(script)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        script.setExecutable(true, false);
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "755", script.getAbsolutePath()}).waitFor();
        } catch (Exception ignored) {}
        return script;
    }

    /**
     * Generate Chroot stop script to cleanly unmount
     */
    public static File createChrootStopScript(File internalBinDir, File rootfsDir) throws IOException {
        File script = new File(internalBinDir, "stop_root.sh");
        StringBuilder sb = new StringBuilder();
        sb.append("#!/system/bin/sh\n");
        sb.append("ROOTFS=\"").append(rootfsDir.getAbsolutePath()).append("\"\n");
        sb.append("for _mp in $(awk -v p=\"$ROOTFS/sdcard/\" 'index($2, p) == 1 { print $2 }' /proc/mounts 2>/dev/null | sort -r); do\n");
        sb.append("    umount -l \"$_mp\" 2>/dev/null\n");
        sb.append("done\n");
        sb.append("umount -l \"$ROOTFS/storage\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/sdcard\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/dev/pts\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/dev\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/sys\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/proc\" 2>/dev/null\n");

        try (FileOutputStream fos = new FileOutputStream(script)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        script.setExecutable(true, false);
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "755", script.getAbsolutePath()}).waitFor();
        } catch (Exception ignored) {}
        return script;
    }

    /**
     * Generate PRoot execution script to run a one-off command non-interactively
     */
    public static File createProotCommandScript(PRootManager prootManager, File rootfsDir, String command) throws IOException {
        setupShizukuIntegration(rootfsDir, prootManager.getShizukuClientExecutable());
        int shizukuBridgePort = -1;
        String shizukuBridgeToken = "";
        try {
            ShizukuBridgeServer bridge = ShizukuBridgeServer.getInstance();
            bridge.ensureStarted();
            shizukuBridgePort = bridge.getPort();
            shizukuBridgeToken = bridge.getToken();
        } catch (IOException ignored) {}
        File internalBinDir = prootManager.getBinDir();
        File script = new File(internalBinDir, "exec_proot_cmd.sh");

        File prootExe = prootManager.getProotExecutable();
        File loaderExe = prootManager.getLoaderExecutable();
        String libPath = prootManager.getLibraryPath();

        File hostTmpDir = new File(internalBinDir.getParentFile(), "tmp");
        if (!hostTmpDir.exists()) hostTmpDir.mkdirs();

        StringBuilder sb = new StringBuilder();
        sb.append("#!/system/bin/sh\n");
        sb.append("export PATH=\"/system/bin:/system/xbin:$PATH\"\n");
        sb.append("unset LD_PRELOAD\n");
        sb.append("export PROOT_NO_SECCOMP=1\n");
        sb.append("export PROOT_IGNORE_MISSING_BINDINGS=1\n");
        sb.append("PROOT=\"").append(prootExe.getAbsolutePath()).append("\"\n");
        sb.append("LOADER=\"").append(loaderExe.getAbsolutePath()).append("\"\n");
        sb.append("ROOTFS=\"").append(rootfsDir.getAbsolutePath()).append("\"\n");
        sb.append("HOST_TMP=\"").append(hostTmpDir.getAbsolutePath()).append("\"\n");

        sb.append("export LD_LIBRARY_PATH=\"").append(libPath).append(":$LD_LIBRARY_PATH\"\n");
        sb.append("export PROOT_LOADER=\"$LOADER\"\n");
        sb.append("export PROOT_TMP_DIR=\"$HOST_TMP\"\n");
        sb.append("export PROOT_L2S_DIR=\"$ROOTFS/.l2s\"\n");

        sb.append("mkdir -p \"$HOST_TMP\" \"$HOST_TMP/shm\" \"$HOST_TMP/.empty_selinux\"\n");
        sb.append("chmod 777 \"$HOST_TMP\" \"$HOST_TMP/shm\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/tmp\"\n");
        sb.append("mkdir -p \"$ROOTFS/.l2s\"\n");
        sb.append("mkdir -p \"$ROOTFS/sys/fs/selinux\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/dev/pts\" \"$ROOTFS/dev/shm\" \"$ROOTFS/dev/fd\" 2>/dev/null\n");
        sb.append("chmod 1777 \"$ROOTFS/tmp\" 2>/dev/null\n");
        sb.append("mkdir -p \"$ROOTFS/root\" 2>/dev/null\n");

        sb.append("if [ ! -x \"$PROOT\" ]; then\n");
        sb.append("    chmod 755 \"$PROOT\" 2>/dev/null\n");
        sb.append("fi\n");
        sb.append("if [ -f \"$LOADER\" ] && [ ! -x \"$LOADER\" ]; then\n");
        sb.append("    chmod 755 \"$LOADER\" 2>/dev/null\n");
        sb.append("fi\n");

        sb.append("TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("if [ -x \"$ROOTFS/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/sh\"\n");
        sb.append("fi\n");

        sb.append("BIND_ARGS=\"\"\n");
        sb.append("[ -d \"/sys/fs/selinux\" ] || BIND_ARGS=\"$BIND_ARGS -b $HOST_TMP/.empty_selinux:/sys/fs/selinux\"\n");
        sb.append("[ -e \"/proc/self/fd\" ] && BIND_ARGS=\"$BIND_ARGS -b /proc/self/fd:/dev/fd\"\n");

        sb.append("ENV_BIN=\"\"\n");
        sb.append("if [ -e \"$ROOTFS/usr/bin/env\" ] || [ -L \"$ROOTFS/usr/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/usr/bin/env\"\n");
        sb.append("elif [ -e \"$ROOTFS/bin/env\" ] || [ -L \"$ROOTFS/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/bin/env\"\n");
        sb.append("fi\n");

        sb.append("EXTRA_PROOT_OPTS=\"--sysvipc -L --kernel-release=6.1.0-Nuxora --fix-selinux-xattr\"\n");
        sb.append("if ! \"$PROOT\" --kill-on-exit --link2symlink $EXTRA_PROOT_OPTS -0 -r \"$ROOTFS\" -b /dev -b /proc -b /sys -w / \"$TARGET_SHELL\" -c \"exit 0\" >/dev/null 2>&1; then\n");
        sb.append("    if \"$PROOT\" --kill-on-exit --link2symlink -0 -r \"$ROOTFS\" -b /dev -b /proc -b /sys -w / \"$TARGET_SHELL\" -c \"exit 0\" >/dev/null 2>&1; then\n");
        sb.append("        EXTRA_PROOT_OPTS=\"\"\n");
        sb.append("    else\n");
        sb.append("        unset PROOT_NO_SECCOMP\n");
        sb.append("        if \"$PROOT\" --kill-on-exit --link2symlink $EXTRA_PROOT_OPTS -0 -r \"$ROOTFS\" -b /dev -b /proc -b /sys -w / \"$TARGET_SHELL\" -c \"exit 0\" >/dev/null 2>&1; then\n");
        sb.append("            :\n");
        sb.append("        else\n");
        sb.append("            EXTRA_PROOT_OPTS=\"\"\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("fi\n");

        sb.append("if [ -n \"$ENV_BIN\" ]; then\n");
        sb.append("    exec \"$PROOT\" \\\n");
        sb.append("      --kill-on-exit \\\n");
        sb.append("      --link2symlink \\\n");
        sb.append("      $EXTRA_PROOT_OPTS \\\n");
        sb.append("      -0 \\\n");
        sb.append("      -r \"$ROOTFS\" \\\n");
        sb.append("      -b /dev \\\n");
        sb.append("      -b /proc \\\n");
        sb.append("      -b /sys \\\n");
        sb.append("      $BIND_ARGS \\\n");
        sb.append("      -b /dev/urandom:/dev/random \\\n");
        sb.append("      -b \"$HOST_TMP/shm:/dev/shm\" \\\n");
        sb.append("      -w /root \\\n");
        sb.append("      \"$ENV_BIN\" -i \\\n");
        sb.append("      HOME=/root \\\n");
        sb.append("      USER=root \\\n");
        sb.append("      LOGNAME=root \\\n");
        sb.append("      SHELL=\"$TARGET_SHELL\" \\\n");
        sb.append("      PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \\\n");
        sb.append("      PYTHONPATH=/usr/local/lib/nuxora_python \\\n");
        if (shizukuBridgePort > 0 && shizukuBridgeToken != null && !shizukuBridgeToken.isEmpty()) {
            sb.append("      NUXORA_SHIZUKU_PORT=\"").append(shizukuBridgePort).append("\" \\\n");
            sb.append("      NUXORA_SHIZUKU_TOKEN=\"").append(shizukuBridgeToken).append("\" \\\n");
        }
        sb.append("      TERM=xterm-256color \\\n");
        sb.append("      LANG=C.UTF-8 \\\n");
        sb.append("      \"$TARGET_SHELL\" -c \"").append(command.replace("\"", "\\\"")).append("\"\n");
        sb.append("else\n");
        sb.append("    export HOME=/root USER=root LOGNAME=root SHELL=\"$TARGET_SHELL\"\n");
        sb.append("    export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\n");
        sb.append("    export PYTHONPATH=/usr/local/lib/nuxora_python TERM=xterm-256color LANG=C.UTF-8\n");
        if (shizukuBridgePort > 0 && shizukuBridgeToken != null && !shizukuBridgeToken.isEmpty()) {
            sb.append("    export NUXORA_SHIZUKU_PORT=\"").append(shizukuBridgePort).append("\" NUXORA_SHIZUKU_TOKEN=\"").append(shizukuBridgeToken).append("\"\n");
        }
        sb.append("    exec \"$PROOT\" \\\n");
        sb.append("      --kill-on-exit \\\n");
        sb.append("      --link2symlink \\\n");
        sb.append("      $EXTRA_PROOT_OPTS \\\n");
        sb.append("      -0 \\\n");
        sb.append("      -r \"$ROOTFS\" \\\n");
        sb.append("      -b /dev \\\n");
        sb.append("      -b /proc \\\n");
        sb.append("      -b /sys \\\n");
        sb.append("      $BIND_ARGS \\\n");
        sb.append("      -b /dev/urandom:/dev/random \\\n");
        sb.append("      -b \"$HOST_TMP/shm:/dev/shm\" \\\n");
        sb.append("      -w /root \\\n");
        sb.append("      \"$TARGET_SHELL\" -c \"").append(command.replace("\"", "\\\"")).append("\"\n");
        sb.append("fi\n");

        try (FileOutputStream fos = new FileOutputStream(script)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        script.setExecutable(true, false);
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "755", script.getAbsolutePath()}).waitFor();
        } catch (Exception ignored) {}
        return script;
    }

    /**
     * Generate Chroot execution script to run a one-off command non-interactively
     */
    public static File createChrootCommandScript(File internalBinDir, File rootfsDir, String command) throws IOException {
        File script = new File(internalBinDir, "exec_chroot_cmd.sh");
        StringBuilder sb = new StringBuilder();
        sb.append("#!/system/bin/sh\n");
        sb.append("ROOTFS=\"").append(rootfsDir.getAbsolutePath()).append("\"\n");
        sb.append("grep -F \"$ROOTFS/proc\" /proc/mounts >/dev/null 2>&1 || mount -t proc proc \"$ROOTFS/proc\"\n");
        sb.append("grep -F \"$ROOTFS/sys\" /proc/mounts >/dev/null 2>&1 || mount -t sysfs sys \"$ROOTFS/sys\"\n");
        sb.append("grep -F \"$ROOTFS/dev\" /proc/mounts >/dev/null 2>&1 || mount -o bind /dev \"$ROOTFS/dev\"\n");
        sb.append("mkdir -p \"$ROOTFS/dev/pts\"\n");
        sb.append("grep -F \"$ROOTFS/dev/pts\" /proc/mounts >/dev/null 2>&1 || mount -t devpts devpts \"$ROOTFS/dev/pts\"\n");

        sb.append("TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("if [ -x \"$ROOTFS/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/bash\"\n");
        sb.append("elif [ -x \"$ROOTFS/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("elif [ -x \"$ROOTFS/usr/bin/sh\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/sh\"\n");
        sb.append("fi\n");

        sb.append("ENV_BIN=\"\"\n");
        sb.append("if [ -e \"$ROOTFS/usr/bin/env\" ] || [ -L \"$ROOTFS/usr/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/usr/bin/env\"\n");
        sb.append("elif [ -e \"$ROOTFS/bin/env\" ] || [ -L \"$ROOTFS/bin/env\" ]; then\n");
        sb.append("    ENV_BIN=\"/bin/env\"\n");
        sb.append("fi\n");
        sb.append("if [ -n \"$ENV_BIN\" ]; then\n");
        sb.append("    chroot \"$ROOTFS\" \"$ENV_BIN\" -i HOME=/root USER=root LOGNAME=root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin PYTHONPATH=/usr/local/lib/nuxora_python TERM=xterm-256color LANG=C.UTF-8 \"$TARGET_SHELL\" -c \"").append(command.replace("\"", "\\\"")).append("\"\n");
        sb.append("else\n");
        sb.append("    HOME=/root USER=root LOGNAME=root PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin PYTHONPATH=/usr/local/lib/nuxora_python TERM=xterm-256color LANG=C.UTF-8 chroot \"$ROOTFS\" \"$TARGET_SHELL\" -c \"").append(command.replace("\"", "\\\"")).append("\"\n");
        sb.append("fi\n");
        sb.append("EXIT_CODE=$?\n");
        sb.append("umount -l \"$ROOTFS/dev/pts\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/dev\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/sys\" 2>/dev/null\n");
        sb.append("umount -l \"$ROOTFS/proc\" 2>/dev/null\n");
        sb.append("exit $EXIT_CODE\n");

        try (FileOutputStream fos = new FileOutputStream(script)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        script.setExecutable(true, false);
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "755", script.getAbsolutePath()}).waitFor();
        } catch (Exception ignored) {}
        return script;
    }

    /**
     * Create setup-user script to create a Linux user with specified groups and sudoers entry
     */
    public static void setupUserScript(File rootfsDir, String username, String password, String groups) throws IOException {
        File binDir = new File(rootfsDir, "usr/local/bin");
        if (!binDir.exists()) {
            binDir.mkdirs();
        }
        File userSetupScript = new File(binDir, "setup-user");
        StringBuilder sb = new StringBuilder();
        sb.append("#!/bin/sh\n");
        sb.append("export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:$PATH\n");
        sb.append("USERNAME=").append(shellSingleQuote(sanitizeUsername(username))).append("\n");
        sb.append("PASSWORD=").append(shellSingleQuote(password != null ? password : "")).append("\n");
        sb.append("GROUPS=").append(shellSingleQuote(groups != null ? groups : "")).append("\n");
        sb.append("\n");
        sb.append("echo \"[Nuxora] Menyiapkan pengguna Linux: $USERNAME...\"\n");
        sb.append("TARGET_SHELL=\"/bin/sh\"\n");
        sb.append("if [ -x \"/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/bin/bash\"\n");
        sb.append("elif [ -x \"/usr/bin/bash\" ]; then\n");
        sb.append("    TARGET_SHELL=\"/usr/bin/bash\"\n");
        sb.append("fi\n");
        sb.append("\n");
        sb.append("if id \"$USERNAME\" >/dev/null 2>&1; then\n");
        sb.append("    echo \"[Nuxora] Pengguna $USERNAME sudah terdaftar.\"\n");
        sb.append("else\n");
        sb.append("    CREATED=0\n");
        sb.append("    if command -v useradd >/dev/null 2>&1; then\n");
        sb.append("        useradd -m -s \"$TARGET_SHELL\" \"$USERNAME\" 2>/dev/null && CREATED=1 || useradd -m \"$USERNAME\" 2>/dev/null && CREATED=1 || true\n");
        sb.append("    fi\n");
        sb.append("    if [ \"$CREATED\" -eq 0 ] && command -v adduser >/dev/null 2>&1; then\n");
        sb.append("        adduser -D -s \"$TARGET_SHELL\" \"$USERNAME\" 2>/dev/null && CREATED=1 || adduser --disabled-password --gecos \"\" \"$USERNAME\" 2>/dev/null && CREATED=1 || adduser -D \"$USERNAME\" 2>/dev/null && CREATED=1 || true\n");
        sb.append("    fi\n");
        sb.append("    if ! grep -q \"^$USERNAME:\" /etc/passwd 2>/dev/null; then\n");
        sb.append("        echo \"$USERNAME:x:1000:1000:$USERNAME,,,:/home/$USERNAME:$TARGET_SHELL\" >> /etc/passwd\n");
        sb.append("        if [ -f /etc/shadow ] && ! grep -q \"^$USERNAME:\" /etc/shadow; then\n");
        sb.append("            echo \"$USERNAME:*:19000:0:99999:7:::\" >> /etc/shadow\n");
        sb.append("        fi\n");
        sb.append("        if [ -f /etc/group ] && ! grep -q \"^$USERNAME:\" /etc/group; then\n");
        sb.append("            echo \"$USERNAME:x:1000:\" >> /etc/group\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("fi\n");
        sb.append("\n");
        sb.append("mkdir -p \"/home/$USERNAME\"\n");
        sb.append("rm -f \"/home/$USERNAME/sdcard\" 2>/dev/null\n");
        sb.append("ln -sf /sdcard \"/home/$USERNAME/sdcard\" 2>/dev/null\n");
        sb.append("chown -R \"$USERNAME:$USERNAME\" \"/home/$USERNAME\" 2>/dev/null || chown -R 1000:1000 \"/home/$USERNAME\" 2>/dev/null || true\n");
        sb.append("chmod 755 \"/home/$USERNAME\" 2>/dev/null || true\n");
        sb.append("\n");
        sb.append("if [ -n \"$PASSWORD\" ]; then\n");
        sb.append("    echo \"$USERNAME:$PASSWORD\" | chpasswd 2>/dev/null || (echo \"$PASSWORD\"; echo \"$PASSWORD\") | passwd \"$USERNAME\" 2>/dev/null || true\n");
        sb.append("    echo \"[Nuxora] Kata sandi untuk $USERNAME telah disetel.\"\n");
        sb.append("else\n");
        sb.append("    passwd -d \"$USERNAME\" 2>/dev/null || true\n");
        sb.append("    echo \"[Nuxora] Pengguna $USERNAME disetel tanpa kata sandi.\"\n");
        sb.append("fi\n");
        sb.append("\n");
        sb.append("for grp in $GROUPS; do\n");
        sb.append("    groupadd -f \"$grp\" 2>/dev/null || addgroup \"$grp\" 2>/dev/null || true\n");
        sb.append("    usermod -aG \"$grp\" \"$USERNAME\" 2>/dev/null || adduser \"$USERNAME\" \"$grp\" 2>/dev/null || gpasswd -a \"$USERNAME\" \"$grp\" 2>/dev/null || true\n");
        sb.append("    if [ -f /etc/group ] && grep -q \"^$grp:\" /etc/group; then\n");
        sb.append("        if ! grep \"^$grp:\" /etc/group | grep -q \"$USERNAME\"; then\n");
        sb.append("            sed -i \"/^$grp:/ s/$/,$USERNAME/; s/:,/:/\" /etc/group 2>/dev/null || true\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("    echo \"[Nuxora] Menambahkan $USERNAME ke grup: $grp\"\n");
        sb.append("done\n");
        sb.append("\n");
        sb.append("if echo \"$GROUPS\" | grep -E \"sudo|wheel\" >/dev/null 2>&1; then\n");
        sb.append("    mkdir -p /etc/sudoers.d 2>/dev/null\n");
        sb.append("    echo \"$USERNAME ALL=(ALL:ALL) NOPASSWD:ALL\" > \"/etc/sudoers.d/01_$USERNAME\"\n");
        sb.append("    chmod 0440 \"/etc/sudoers.d/01_$USERNAME\" 2>/dev/null || true\n");
        sb.append("    if [ -f /etc/sudoers ]; then\n");
        sb.append("        if ! grep -q \"sudoers.d\" /etc/sudoers; then\n");
        sb.append("            echo \"@includedir /etc/sudoers.d\" >> /etc/sudoers 2>/dev/null || true\n");
        sb.append("        fi\n");
        sb.append("        if ! grep -q \"$USERNAME ALL\" /etc/sudoers; then\n");
        sb.append("            echo \"$USERNAME ALL=(ALL:ALL) NOPASSWD:ALL\" >> /etc/sudoers 2>/dev/null || true\n");
        sb.append("        fi\n");
        sb.append("    fi\n");
        sb.append("    echo \"[Nuxora] Akses sudo telah dikonfigurasi untuk $USERNAME.\"\n");
        sb.append("fi\n");
        sb.append("\n");
        sb.append("PROFILE=\"/home/$USERNAME/.profile\"\n");
        sb.append("if [ ! -f \"$PROFILE\" ]; then\n");
        sb.append("    echo \"export HOME=\\\"/home/$USERNAME\\\"\" > \"$PROFILE\"\n");
        sb.append("    echo \"export PS1='\\\\[\\\\033[01;32m\\\\]\\\\u@\\\\h\\\\[\\\\033[00m\\\\]:\\\\[\\\\033[01;34m\\\\]\\\\w\\\\[\\\\033[00m\\\\]$ '\" >> \"$PROFILE\"\n");
        sb.append("    echo \"export TERM=xterm-256color\" >> \"$PROFILE\"\n");
        sb.append("    echo \"export LANG=C.UTF-8\" >> \"$PROFILE\"\n");
        sb.append("    echo \"export PYTHONPATH=/usr/local/lib/nuxora_python:$PYTHONPATH\" >> \"$PROFILE\"\n");
        sb.append("    chown \"$USERNAME:$USERNAME\" \"$PROFILE\" 2>/dev/null || chown 1000:1000 \"$PROFILE\" 2>/dev/null || true\n");
        sb.append("fi\n");
        sb.append("BASHRC=\"/home/$USERNAME/.bashrc\"\n");
        sb.append("if [ ! -f \"$BASHRC\" ]; then\n");
        sb.append("    echo \"export HOME=\\\"/home/$USERNAME\\\"\" > \"$BASHRC\"\n");
        sb.append("    echo \"export PS1='\\\\[\\\\033[01;32m\\\\]\\\\u@\\\\h\\\\[\\\\033[00m\\\\]:\\\\[\\\\033[01;34m\\\\]\\\\w\\\\[\\\\033[00m\\\\]$ '\" >> \"$BASHRC\"\n");
        sb.append("    echo \"export TERM=xterm-256color\" >> \"$BASHRC\"\n");
        sb.append("    echo \"export LANG=C.UTF-8\" >> \"$BASHRC\"\n");
        sb.append("    echo \"export PYTHONPATH=/usr/local/lib/nuxora_python:$PYTHONPATH\" >> \"$BASHRC\"\n");
        sb.append("    chown \"$USERNAME:$USERNAME\" \"$BASHRC\" 2>/dev/null || chown 1000:1000 \"$BASHRC\" 2>/dev/null || true\n");
        sb.append("fi\n");
        sb.append("if [ -d \"/sdcard\" ]; then\n");
        sb.append("    ln -sf /sdcard \"/home/$USERNAME/sdcard\" 2>/dev/null || true\n");
        sb.append("fi\n");
        sb.append("echo \"[Nuxora] Konfigurasi pengguna $USERNAME selesai!\"\n");

        try (FileOutputStream fos = new FileOutputStream(userSetupScript)) {
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        userSetupScript.setExecutable(true, false);
        try {
            Runtime.getRuntime().exec(new String[]{"chmod", "755", userSetupScript.getAbsolutePath()}).waitFor();
        } catch (Exception ignored) {}
    }
}
