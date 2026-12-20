package com.example.npjava.jdbc;

import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteProgram;
import android.database.sqlite.SQLiteStatement;

import com.example.npjava.DbEngine;
import com.example.npjava.SqlUtil;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Savepoint;
import java.sql.Statement;
import java.util.Collections;
import java.util.Map;

/** JDBC Connection on top of android.database.sqlite.SQLiteDatabase. */
public class JConnection {

    final SQLiteDatabase db;
    final String url;
    private Connection self;
    private boolean autoCommit = true;
    private boolean closed;
    private int isolation = Connection.TRANSACTION_SERIALIZABLE;
    private int savepointCounter;

    JConnection(SQLiteDatabase db, String url) {
        this.db = db;
        this.url = url;
    }

    static Connection open(SQLiteDatabase db, String url) {
        JConnection impl = new JConnection(db, url);
        impl.self = JdbcProxy.wrap(Connection.class, impl);
        return impl.self;
    }

    Connection self() {
        return self;
    }

    boolean isAutoCommit() {
        return autoCommit;
    }

    void checkOpen() throws SQLException {
        if (closed || !db.isOpen()) throw new SQLException("Connection is closed");
    }

    // ------------------------------------------------------------ execution core

    static SQLException wrap(RuntimeException e) {
        String msg = e.getMessage() != null ? e.getMessage() : e.toString();
        String state = (e instanceof SQLiteConstraintException) ? "23000" : "HY000";
        return new SQLException(msg, state, e);
    }

    static String strip(String sql) {
        String s = sql.trim();
        while (s.endsWith(";")) s = s.substring(0, s.length() - 1).trim();
        return s;
    }

    static void bind(SQLiteProgram p, int index, Object v) {
        if (v == null) p.bindNull(index);
        else if (v instanceof byte[]) p.bindBlob(index, (byte[]) v);
        else if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte)
            p.bindLong(index, ((Number) v).longValue());
        else if (v instanceof Double || v instanceof Float) p.bindDouble(index, ((Number) v).doubleValue());
        else if (v instanceof Boolean) p.bindLong(index, ((Boolean) v) ? 1 : 0);
        else p.bindString(index, v.toString());
    }

    /** Runs a statement that returns rows. */
    Rows query(String sql, Object[] args) throws SQLException {
        checkOpen();
        final String text = strip(sql);
        final Object[] a = args;
        Cursor c = null;
        try {
            c = db.rawQueryWithFactory((database, driver, editTable, query) -> {
                if (a != null) {
                    for (int i = 0; i < a.length; i++) bind(query, i + 1, a[i]);
                }
                return new SQLiteCursor(driver, editTable, query);
            }, text, null, null);
            return new Rows.OfCursor(c); // getCount() runs the query so errors surface here
        } catch (RuntimeException e) {
            if (c != null) {
                try { c.close(); } catch (RuntimeException ignored) {}
            }
            throw wrap(e);
        }
    }

    /** Runs a statement that does not return rows; returns the number of rows changed (0 for DDL). */
    int update(String sql, Object[] args) throws SQLException {
        checkOpen();
        final String text = strip(sql);
        try {
            if (SqlUtil.isDml(text) && !SqlUtil.hasReturning(text)) {
                SQLiteStatement st = db.compileStatement(text);
                try {
                    if (args != null) {
                        for (int i = 0; i < args.length; i++) bind(st, i + 1, args[i]);
                    }
                    return st.executeUpdateDelete();
                } finally {
                    st.close();
                }
            }
            if (SqlUtil.returnsRows(text)) {
                Rows r = query(text, args);
                r.close();
                return 0;
            }
            if (args != null && args.length > 0) db.execSQL(text, args);
            else DbEngine.execSafe(db, text);
            return 0;
        } catch (RuntimeException e) {
            throw wrap(e);
        }
    }

    long lastInsertRowId() throws SQLException {
        checkOpen();
        try {
            return DatabaseUtils.longForQuery(db, "SELECT last_insert_rowid()", null);
        } catch (RuntimeException e) {
            throw wrap(e);
        }
    }

    // ------------------------------------------------------------ Connection API

    public Statement createStatement() throws SQLException {
        checkOpen();
        JStatement impl = new JStatement(this);
        Statement s = JdbcProxy.wrap(Statement.class, impl);
        impl.setSelf(s);
        return s;
    }

    public Statement createStatement(int type, int concurrency) throws SQLException { return createStatement(); }
    public Statement createStatement(int type, int concurrency, int holdability) throws SQLException { return createStatement(); }

    public PreparedStatement prepareStatement(String sql) throws SQLException {
        checkOpen();
        if (sql == null) throw new SQLException("SQL is null");
        JPreparedStatement impl = new JPreparedStatement(this, sql);
        PreparedStatement s = JdbcProxy.wrap(PreparedStatement.class, impl);
        impl.setSelf(s);
        return s;
    }

    public PreparedStatement prepareStatement(String sql, int autoGeneratedKeys) throws SQLException { return prepareStatement(sql); }
    public PreparedStatement prepareStatement(String sql, int[] columnIndexes) throws SQLException { return prepareStatement(sql); }
    public PreparedStatement prepareStatement(String sql, String[] columnNames) throws SQLException { return prepareStatement(sql); }
    public PreparedStatement prepareStatement(String sql, int type, int concurrency) throws SQLException { return prepareStatement(sql); }
    public PreparedStatement prepareStatement(String sql, int type, int concurrency, int holdability) throws SQLException { return prepareStatement(sql); }

    public String nativeSQL(String sql) { return sql; }

    public void setAutoCommit(boolean enable) throws SQLException {
        checkOpen();
        if (enable == autoCommit) return;
        try {
            if (enable) {
                if (db.inTransaction()) {
                    db.setTransactionSuccessful();
                    db.endTransaction();
                }
            } else {
                db.beginTransactionNonExclusive();
            }
        } catch (RuntimeException e) {
            throw wrap(e);
        }
        autoCommit = enable;
    }

    public boolean getAutoCommit() { return autoCommit; }

    public void commit() throws SQLException {
        checkOpen();
        if (autoCommit) throw new SQLException("Cannot commit while auto-commit is enabled");
        try {
            if (db.inTransaction()) {
                db.setTransactionSuccessful();
                db.endTransaction();
            }
            db.beginTransactionNonExclusive();
        } catch (RuntimeException e) {
            throw wrap(e);
        }
    }

    public void rollback() throws SQLException {
        checkOpen();
        if (autoCommit) throw new SQLException("Cannot rollback while auto-commit is enabled");
        try {
            if (db.inTransaction()) db.endTransaction(); // no setTransactionSuccessful => rollback
            db.beginTransactionNonExclusive();
        } catch (RuntimeException e) {
            throw wrap(e);
        }
    }

    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (!autoCommit && db.inTransaction()) db.endTransaction();
        } catch (RuntimeException ignored) {
        }
        try {
            db.close();
        } catch (RuntimeException ignored) {
        }
    }

    public boolean isClosed() { return closed || !db.isOpen(); }

    public DatabaseMetaData getMetaData() throws SQLException {
        checkOpen();
        return JdbcProxy.wrap(DatabaseMetaData.class, new JDatabaseMetaData(this));
    }

    public void setReadOnly(boolean readOnly) {}
    public boolean isReadOnly() { return false; }
    public void setCatalog(String catalog) {}
    public String getCatalog() { return null; }
    public void setSchema(String schema) {}
    public String getSchema() { return null; }
    public void setTransactionIsolation(int level) { isolation = level; }
    public int getTransactionIsolation() { return isolation; }
    public SQLWarning getWarnings() { return null; }
    public void clearWarnings() {}
    public Map<String, Class<?>> getTypeMap() { return Collections.emptyMap(); }
    public void setTypeMap(Map<String, Class<?>> map) {}
    public void setHoldability(int h) {}
    public int getHoldability() { return java.sql.ResultSet.CLOSE_CURSORS_AT_COMMIT; }

    public boolean isValid(int timeout) {
        if (isClosed()) return false;
        try {
            DatabaseUtils.longForQuery(db, "SELECT 1", null);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------ savepoints

    private static final class JSavepoint implements Savepoint {
        final int id;
        final String name;

        JSavepoint(int id, String name) {
            this.id = id;
            this.name = name;
        }

        @Override public int getSavepointId() { return id; }
        @Override public String getSavepointName() { return name; }
    }

    public Savepoint setSavepoint() throws SQLException {
        return createSavepoint(null);
    }

    public Savepoint setSavepoint(String name) throws SQLException {
        return createSavepoint(name);
    }

    private Savepoint createSavepoint(String name) throws SQLException {
        checkOpen();
        if (autoCommit) throw new SQLException("Cannot set a savepoint while auto-commit is enabled");
        int id = ++savepointCounter;
        String real = name != null ? name : "np_sp_" + id;
        update("SAVEPOINT " + SqlUtil.quoteId(real), null);
        return new JSavepoint(id, real);
    }

    public void rollback(Savepoint sp) throws SQLException {
        update("ROLLBACK TO " + SqlUtil.quoteId(sp.getSavepointName()), null);
    }

    public void releaseSavepoint(Savepoint sp) throws SQLException {
        update("RELEASE " + SqlUtil.quoteId(sp.getSavepointName()), null);
    }
}
