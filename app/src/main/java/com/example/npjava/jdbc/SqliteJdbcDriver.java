package com.example.npjava.jdbc;

import android.database.sqlite.SQLiteDatabase;

import com.example.npjava.DbEngine;
import com.example.npjava.DbPaths;

import java.io.File;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Enumeration;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * JDBC driver for SQLite, implemented on Android's built-in SQLite engine.
 *
 * Supported urls:
 *   jdbc:sqlite:school.db           file inside the Databases folder (shared with the Database Manager)
 *   jdbc:sqlite:/full/path/x.db     absolute path
 *   jdbc:sqlite::memory:            private in-memory database
 *   jdbc:sqlite:school.db?foreign_keys=true
 */
public class SqliteJdbcDriver implements Driver {

    public static final String PREFIX = "jdbc:sqlite:";

    /** Registers the driver with DriverManager (idempotent). */
    public static synchronized void register() {
        try {
            Enumeration<Driver> all = DriverManager.getDrivers();
            while (all.hasMoreElements()) {
                if (all.nextElement() instanceof SqliteJdbcDriver) return;
            }
            DriverManager.registerDriver(new SqliteJdbcDriver());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean acceptsURL(String url) {
        return url != null && url.regionMatches(true, 0, PREFIX, 0, PREFIX.length());
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) return null;

        String target = url.substring(PREFIX.length()).trim();
        boolean foreignKeys = false;
        int q = target.indexOf('?');
        if (q >= 0) {
            for (String kv : target.substring(q + 1).split("&")) {
                String[] p = kv.split("=", 2);
                if (p[0].trim().equalsIgnoreCase("foreign_keys") && p.length == 2) {
                    foreignKeys = p[1].trim().equalsIgnoreCase("true") || p[1].trim().equals("1");
                }
            }
            target = target.substring(0, q);
        }
        if (target.startsWith("file:")) target = target.substring(5);
        if (info != null && "true".equalsIgnoreCase(info.getProperty("foreign_keys"))) foreignKeys = true;

        try {
            SQLiteDatabase db;
            if (target.isEmpty() || target.equals(":memory:")) {
                db = SQLiteDatabase.create(null);
            } else {
                File file = DbPaths.resolve(target);
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                // NO_LOCALIZED_COLLATORS keeps Android from adding its private android_metadata table.
                db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null,
                        SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.CREATE_IF_NECESSARY
                                | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            }
            DbEngine.installDual(db); // Oracle style: SELECT 1 FROM dual
            // Rollback journal instead of WAL: no -wal/-shm side files, safe on shared storage.
            db.disableWriteAheadLogging();
            if (foreignKeys) db.setForeignKeyConstraintsEnabled(true);
            return JConnection.open(db, url);
        } catch (RuntimeException e) {
            throw JConnection.wrap(e);
        }
    }

    @Override public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
    @Override public int getMajorVersion() { return 1; }
    @Override public int getMinorVersion() { return 0; }
    @Override public boolean jdbcCompliant() { return false; }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        throw new SQLFeatureNotSupportedException();
    }
}
