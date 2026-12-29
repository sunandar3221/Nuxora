package com.nuxora.app.data.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.nuxora.app.data.model.ExecutionMode;
import com.nuxora.app.data.model.InstalledDistro;

import java.util.ArrayList;
import java.util.List;

public class DistroDatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "nuxora.db";
    private static final int DATABASE_VERSION = 5;

    public static final String TABLE_INSTALLED = "installed_distros";
    public static final String COL_ID = "id";
    public static final String COL_NAME = "name";
    public static final String COL_DISTRO_KEY = "distro_key";
    public static final String COL_ROOTFS_PATH = "rootfs_path";
    public static final String COL_EXECUTION_MODE = "execution_mode";
    public static final String COL_IS_RUNNING = "is_running";
    public static final String COL_MOUNT_SDCARD = "mount_sdcard";
    public static final String COL_INSTALLED_AT = "installed_at";
    public static final String COL_DISK_USAGE = "disk_usage";
    public static final String COL_CUSTOM_SHELL = "custom_shell";
    public static final String COL_DEFAULT_USER = "default_user";
    public static final String COL_BYPASS_SDCARD_PROTECTION = "bypass_sdcard_protection";
    public static final String COL_ALLOWED_SDCARD_FOLDERS = "allowed_sdcard_folders";
    public static final String COL_BYPASS_LAST_ACTIVITY_AT = "bypass_last_activity_at";

    private static DistroDatabaseHelper instance;

    public static synchronized DistroDatabaseHelper getInstance(Context context) {
        if (instance == null) {
            instance = new DistroDatabaseHelper(context.getApplicationContext());
        }
        return instance;
    }

    public DistroDatabaseHelper(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        String createTable = "CREATE TABLE " + TABLE_INSTALLED + " (" +
                COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                COL_NAME + " TEXT, " +
                COL_DISTRO_KEY + " TEXT, " +
                COL_ROOTFS_PATH + " TEXT, " +
                COL_EXECUTION_MODE + " TEXT, " +
                COL_IS_RUNNING + " INTEGER, " +
                COL_MOUNT_SDCARD + " INTEGER, " +
                COL_INSTALLED_AT + " INTEGER, " +
                COL_DISK_USAGE + " TEXT, " +
                COL_CUSTOM_SHELL + " TEXT, " +
                COL_DEFAULT_USER + " TEXT, " +
                COL_BYPASS_SDCARD_PROTECTION + " INTEGER DEFAULT 0, " +
                COL_ALLOWED_SDCARD_FOLDERS + " TEXT DEFAULT '', " +
                COL_BYPASS_LAST_ACTIVITY_AT + " INTEGER DEFAULT 0)";
        db.execSQL(createTable);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_INSTALLED + " ADD COLUMN " + COL_DEFAULT_USER + " TEXT DEFAULT 'root'");
            } catch (Exception ignored) {}
        }
        if (oldVersion < 3) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_INSTALLED + " ADD COLUMN " + COL_BYPASS_SDCARD_PROTECTION + " INTEGER DEFAULT 0");
            } catch (Exception ignored) {}
        }
        if (oldVersion < 4) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_INSTALLED + " ADD COLUMN " + COL_ALLOWED_SDCARD_FOLDERS + " TEXT DEFAULT ''");
            } catch (Exception ignored) {}
        }
        if (oldVersion < 5) {
            try {
                db.execSQL("ALTER TABLE " + TABLE_INSTALLED + " ADD COLUMN " + COL_BYPASS_LAST_ACTIVITY_AT + " INTEGER DEFAULT 0");
            } catch (Exception ignored) {}
        }
    }

    public synchronized long insertDistro(InstalledDistro distro) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_NAME, distro.getName());
        cv.put(COL_DISTRO_KEY, distro.getDistroKey());
        cv.put(COL_ROOTFS_PATH, distro.getRootfsPath());
        cv.put(COL_EXECUTION_MODE, distro.getExecutionMode().name());
        cv.put(COL_IS_RUNNING, distro.isRunning() ? 1 : 0);
        cv.put(COL_MOUNT_SDCARD, distro.isMountSdcard() ? 1 : 0);
        cv.put(COL_INSTALLED_AT, distro.getInstalledAt());
        cv.put(COL_DISK_USAGE, distro.getDiskUsage());
        cv.put(COL_CUSTOM_SHELL, distro.getCustomShell());
        cv.put(COL_DEFAULT_USER, distro.getDefaultUser());
        cv.put(COL_BYPASS_SDCARD_PROTECTION, distro.isBypassSdcardProtection() ? 1 : 0);
        cv.put(COL_ALLOWED_SDCARD_FOLDERS, distro.getAllowedSdcardFolders());
        cv.put(COL_BYPASS_LAST_ACTIVITY_AT, distro.getBypassLastActivityAt());
        return db.insert(TABLE_INSTALLED, null, cv);
    }

    public synchronized void updateRunningStatus(long id, boolean isRunning) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_IS_RUNNING, isRunning ? 1 : 0);
        db.update(TABLE_INSTALLED, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateMountSdcard(long id, boolean mountSdcard) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_MOUNT_SDCARD, mountSdcard ? 1 : 0);
        db.update(TABLE_INSTALLED, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateBypassSdcardProtection(long id, boolean bypass) {
        updateBypassSdcardProtection(id, bypass, bypass ? System.currentTimeMillis() : 0L);
    }

    public synchronized void updateBypassSdcardProtection(long id, boolean bypass, long lastActivityAt) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_BYPASS_SDCARD_PROTECTION, bypass ? 1 : 0);
        cv.put(COL_BYPASS_LAST_ACTIVITY_AT, bypass ? lastActivityAt : 0L);
        db.update(TABLE_INSTALLED, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateBypassLastActivityAt(long id, long lastActivityAt) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_BYPASS_LAST_ACTIVITY_AT, lastActivityAt);
        db.update(TABLE_INSTALLED, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateAllowedSdcardFolders(long id, String allowedFolders) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_ALLOWED_SDCARD_FOLDERS, allowedFolders != null ? allowedFolders : "");
        db.update(TABLE_INSTALLED, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void updateDiskUsage(long id, String usage) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(COL_DISK_USAGE, usage);
        db.update(TABLE_INSTALLED, cv, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    public synchronized void deleteDistro(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete(TABLE_INSTALLED, COL_ID + "=?", new String[]{String.valueOf(id)});
    }

    private ExecutionMode parseExecutionMode(String modeStr) {
        if (modeStr == null || modeStr.trim().isEmpty()) {
            return ExecutionMode.PROOT;
        }
        try {
            return ExecutionMode.valueOf(modeStr);
        } catch (Exception e) {
            return ExecutionMode.PROOT;
        }
    }

    public synchronized List<InstalledDistro> getAllInstalledDistros() {
        List<InstalledDistro> list = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_INSTALLED, null, null, null, null, null, COL_ID + " DESC")) {
            if (cursor != null && cursor.moveToFirst()) {
                do {
                    InstalledDistro distro = new InstalledDistro();
                    distro.setId(cursor.getLong(cursor.getColumnIndexOrThrow(COL_ID)));
                    distro.setName(cursor.getString(cursor.getColumnIndexOrThrow(COL_NAME)));
                    distro.setDistroKey(cursor.getString(cursor.getColumnIndexOrThrow(COL_DISTRO_KEY)));
                    distro.setRootfsPath(cursor.getString(cursor.getColumnIndexOrThrow(COL_ROOTFS_PATH)));
                    String modeStr = cursor.getString(cursor.getColumnIndexOrThrow(COL_EXECUTION_MODE));
                    distro.setExecutionMode(parseExecutionMode(modeStr));
                    distro.setRunning(cursor.getInt(cursor.getColumnIndexOrThrow(COL_IS_RUNNING)) == 1);
                    distro.setMountSdcard(cursor.getInt(cursor.getColumnIndexOrThrow(COL_MOUNT_SDCARD)) == 1);
                    distro.setInstalledAt(cursor.getLong(cursor.getColumnIndexOrThrow(COL_INSTALLED_AT)));
                    distro.setDiskUsage(cursor.getString(cursor.getColumnIndexOrThrow(COL_DISK_USAGE)));
                    distro.setCustomShell(cursor.getString(cursor.getColumnIndexOrThrow(COL_CUSTOM_SHELL)));
                    int userIdx = cursor.getColumnIndex(COL_DEFAULT_USER);
                    if (userIdx >= 0 && !cursor.isNull(userIdx)) {
                        distro.setDefaultUser(cursor.getString(userIdx));
                    } else {
                        distro.setDefaultUser("root");
                    }
                    int bypassIdx = cursor.getColumnIndex(COL_BYPASS_SDCARD_PROTECTION);
                    if (bypassIdx >= 0 && !cursor.isNull(bypassIdx)) {
                        distro.setBypassSdcardProtection(cursor.getInt(bypassIdx) == 1);
                    }
                    int allowedIdx = cursor.getColumnIndex(COL_ALLOWED_SDCARD_FOLDERS);
                    if (allowedIdx >= 0 && !cursor.isNull(allowedIdx)) {
                        distro.setAllowedSdcardFolders(cursor.getString(allowedIdx));
                    }
                    int lastActIdx = cursor.getColumnIndex(COL_BYPASS_LAST_ACTIVITY_AT);
                    if (lastActIdx >= 0 && !cursor.isNull(lastActIdx)) {
                        distro.setBypassLastActivityAt(cursor.getLong(lastActIdx));
                    }
                    list.add(distro);
                } while (cursor.moveToNext());
            }
        }
        return list;
    }

    public synchronized InstalledDistro getDistroById(long id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor cursor = db.query(TABLE_INSTALLED, null, COL_ID + "=?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                InstalledDistro distro = new InstalledDistro();
                distro.setId(cursor.getLong(cursor.getColumnIndexOrThrow(COL_ID)));
                distro.setName(cursor.getString(cursor.getColumnIndexOrThrow(COL_NAME)));
                distro.setDistroKey(cursor.getString(cursor.getColumnIndexOrThrow(COL_DISTRO_KEY)));
                distro.setRootfsPath(cursor.getString(cursor.getColumnIndexOrThrow(COL_ROOTFS_PATH)));
                distro.setExecutionMode(parseExecutionMode(cursor.getString(cursor.getColumnIndexOrThrow(COL_EXECUTION_MODE))));
                distro.setRunning(cursor.getInt(cursor.getColumnIndexOrThrow(COL_IS_RUNNING)) == 1);
                distro.setMountSdcard(cursor.getInt(cursor.getColumnIndexOrThrow(COL_MOUNT_SDCARD)) == 1);
                distro.setInstalledAt(cursor.getLong(cursor.getColumnIndexOrThrow(COL_INSTALLED_AT)));
                distro.setDiskUsage(cursor.getString(cursor.getColumnIndexOrThrow(COL_DISK_USAGE)));
                distro.setCustomShell(cursor.getString(cursor.getColumnIndexOrThrow(COL_CUSTOM_SHELL)));
                int userIdx = cursor.getColumnIndex(COL_DEFAULT_USER);
                if (userIdx >= 0 && !cursor.isNull(userIdx)) {
                    distro.setDefaultUser(cursor.getString(userIdx));
                } else {
                    distro.setDefaultUser("root");
                }
                int bypassIdx = cursor.getColumnIndex(COL_BYPASS_SDCARD_PROTECTION);
                if (bypassIdx >= 0 && !cursor.isNull(bypassIdx)) {
                    distro.setBypassSdcardProtection(cursor.getInt(bypassIdx) == 1);
                }
                int allowedIdx = cursor.getColumnIndex(COL_ALLOWED_SDCARD_FOLDERS);
                if (allowedIdx >= 0 && !cursor.isNull(allowedIdx)) {
                    distro.setAllowedSdcardFolders(cursor.getString(allowedIdx));
                }
                int lastActIdx = cursor.getColumnIndex(COL_BYPASS_LAST_ACTIVITY_AT);
                if (lastActIdx >= 0 && !cursor.isNull(lastActIdx)) {
                    distro.setBypassLastActivityAt(cursor.getLong(lastActIdx));
                }
                return distro;
            }
        }
        return null;
    }
}
