package com.nuxora.app.data.model;

import java.io.Serializable;

public class InstalledDistro implements Serializable {
    private long id;
    private String name;
    private String distroKey;
    private String rootfsPath;
    private ExecutionMode executionMode;
    private boolean isRunning;
    private boolean mountSdcard;
    private long installedAt;
    private String diskUsage;
    private String customShell;
    private String defaultUser;
    private boolean bypassSdcardProtection;
    private long bypassLastActivityAt;
    private String allowedSdcardFolders;

    public InstalledDistro() {
        this.installedAt = System.currentTimeMillis();
        this.mountSdcard = true;
        this.isRunning = false;
        this.diskUsage = "0 MB";
        this.defaultUser = "root";
        this.bypassSdcardProtection = false;
        this.bypassLastActivityAt = 0L;
        this.allowedSdcardFolders = "";
    }

    public InstalledDistro(String name, String distroKey, String rootfsPath, ExecutionMode executionMode) {
        this();
        this.name = name;
        this.distroKey = distroKey;
        this.rootfsPath = rootfsPath;
        this.executionMode = executionMode;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDistroKey() {
        return distroKey;
    }

    public void setDistroKey(String distroKey) {
        this.distroKey = distroKey;
    }

    public String getRootfsPath() {
        return rootfsPath;
    }

    public void setRootfsPath(String rootfsPath) {
        this.rootfsPath = rootfsPath;
    }

    public ExecutionMode getExecutionMode() {
        return executionMode;
    }

    public void setExecutionMode(ExecutionMode executionMode) {
        this.executionMode = executionMode;
    }

    public boolean isRunning() {
        return isRunning;
    }

    public void setRunning(boolean running) {
        isRunning = running;
    }

    public boolean isMountSdcard() {
        return mountSdcard;
    }

    public void setMountSdcard(boolean mountSdcard) {
        this.mountSdcard = mountSdcard;
    }

    public long getInstalledAt() {
        return installedAt;
    }

    public void setInstalledAt(long installedAt) {
        this.installedAt = installedAt;
    }

    public String getDiskUsage() {
        return diskUsage;
    }

    public void setDiskUsage(String diskUsage) {
        this.diskUsage = diskUsage;
    }

    public String getCustomShell() {
        return customShell != null && !customShell.isEmpty() ? customShell : "/bin/bash";
    }

    public void setCustomShell(String customShell) {
        this.customShell = customShell;
    }

    public String getDefaultUser() {
        return defaultUser != null && !defaultUser.isEmpty() ? defaultUser : "root";
    }

    public void setDefaultUser(String defaultUser) {
        this.defaultUser = defaultUser;
    }

    public boolean isBypassSdcardProtection() {
        return bypassSdcardProtection;
    }

    public void setBypassSdcardProtection(boolean bypassSdcardProtection) {
        this.bypassSdcardProtection = bypassSdcardProtection;
    }

    public long getBypassLastActivityAt() {
        return bypassLastActivityAt;
    }

    public void setBypassLastActivityAt(long bypassLastActivityAt) {
        this.bypassLastActivityAt = bypassLastActivityAt;
    }

    public String getAllowedSdcardFolders() {
        return allowedSdcardFolders != null ? allowedSdcardFolders : "";
    }

    public void setAllowedSdcardFolders(String allowedSdcardFolders) {
        this.allowedSdcardFolders = allowedSdcardFolders != null ? allowedSdcardFolders : "";
    }
}
