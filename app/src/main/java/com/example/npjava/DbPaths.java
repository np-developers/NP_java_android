package com.example.npjava;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;

import java.io.File;

/**
 * Decides where SQLite database files live.
 *
 * Shared by the Database Manager screen and the JDBC driver, so a program that opens
 * "jdbc:sqlite:school.db" and the Database Manager see exactly the same file.
 *
 * Databases are kept in Storage/NPjava/Databases when storage permission is available,
 * otherwise in the app-private files directory.
 */
public final class DbPaths {

    private static volatile File dir;
    private static volatile boolean shared;

    private DbPaths() {}

    /** (Re)computes the database directory. Cheap; safe to call on every resume. */
    public static synchronized File init(Context context) {
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        File chosen = null;
        boolean useShared = false;
        if (hasStorageAccess(app)) {
            File d = new File(Environment.getExternalStorageDirectory(), "NPjava/Databases");
            if ((d.exists() || d.mkdirs()) && d.canWrite()) {
                chosen = d;
                useShared = true;
            }
        }
        if (chosen == null) {
            File d = new File(app.getFilesDir(), "Databases");
            if (!d.exists()) d.mkdirs();
            chosen = d;
        }
        dir = chosen;
        shared = useShared;
        return chosen;
    }

    private static boolean hasStorageAccess(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return Environment.isExternalStorageManager();
            }
            return c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Current database directory (init() must have been called once). */
    public static File dir() {
        File d = dir;
        if (d == null) {
            d = new File(System.getProperty("java.io.tmpdir", "/data/local/tmp"), "np_databases");
            if (!d.exists()) d.mkdirs();
        }
        return d;
    }

    /** True when databases are stored in Storage/NPjava/Databases (visible in file managers). */
    public static boolean isSharedStorage() {
        return shared;
    }

    /** Human readable location shown in the UI. */
    public static String displayPath() {
        return shared ? "Storage/NPjava/Databases/" : "App storage/Databases/";
    }

    /** Resolves a name or path used in a JDBC url or in the UI. */
    public static File resolve(String nameOrPath) {
        if (nameOrPath.startsWith("/")) return new File(nameOrPath);
        return new File(dir(), nameOrPath);
    }

    public static boolean isDatabaseFileName(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3") || n.endsWith(".db3");
    }
}
