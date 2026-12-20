package com.example.npjava.jdbc;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** JDBC PreparedStatement with typed parameter binding. */
public class JPreparedStatement extends JStatement {

    private final String sql;
    private final int paramCount;
    private Object[] params;
    private final List<Object[]> batchArgs = new ArrayList<>();

    JPreparedStatement(JConnection conn, String sql) {
        super(conn);
        this.sql = sql;
        this.paramCount = countParams(sql);
        this.params = new Object[paramCount];
    }

    /** Number of '?' placeholders outside quotes and comments. */
    static int countParams(String sql) {
        int n = sql.length();
        int count = 0;
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                int j = i + 1;
                while (j < n) {
                    if (sql.charAt(j) == c) {
                        if (j + 1 < n && sql.charAt(j + 1) == c) { j += 2; continue; }
                        break;
                    }
                    j++;
                }
                i = j + 1;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int j = sql.indexOf('\n', i);
                i = j < 0 ? n : j;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int j = sql.indexOf("*/", i + 2);
                i = j < 0 ? n : j + 2;
            } else {
                if (c == '?') count++;
                i++;
            }
        }
        return count;
    }

    private void set(int index, Object value) throws SQLException {
        open();
        if (index < 1 || index > paramCount) {
            throw new SQLException("Parameter index out of range: " + index + " (statement has " + paramCount + " parameters)");
        }
        params[index - 1] = value;
    }

    // ------------------------------------------------------------ execution

    public ResultSet executeQuery() throws SQLException {
        if (!run(sql, params.clone())) throw new SQLException("The statement does not return a result set; use executeUpdate()");
        return getResultSet();
    }

    public int executeUpdate() throws SQLException {
        run(sql, params.clone());
        if (getResultSet() != null) {
            closeResult();
            updateCount = 0;
        }
        return updateCount;
    }

    public boolean execute() throws SQLException {
        return run(sql, params.clone());
    }

    public void clearParameters() throws SQLException {
        open();
        params = new Object[paramCount];
    }

    public void addBatch() throws SQLException {
        open();
        batchArgs.add(params.clone());
    }

    @Override
    public void clearBatch() throws SQLException {
        open();
        batchArgs.clear();
    }

    @Override
    public int[] executeBatch() throws SQLException {
        List<BatchWork> work = new ArrayList<>();
        for (final Object[] args : batchArgs) {
            work.add(() -> {
                run(sql, args);
                if (getResultSet() != null) {
                    closeResult();
                    updateCount = 0;
                }
                return updateCount < 0 ? 0 : updateCount;
            });
        }
        try {
            return runBatch(work);
        } finally {
            batchArgs.clear();
        }
    }

    public ResultSetMetaData getMetaData() { return null; }

    // ------------------------------------------------------------ setters

    public void setNull(int i, int sqlType) throws SQLException { set(i, null); }
    public void setNull(int i, int sqlType, String typeName) throws SQLException { set(i, null); }
    public void setBoolean(int i, boolean v) throws SQLException { set(i, v ? 1L : 0L); }
    public void setByte(int i, byte v) throws SQLException { set(i, (long) v); }
    public void setShort(int i, short v) throws SQLException { set(i, (long) v); }
    public void setInt(int i, int v) throws SQLException { set(i, (long) v); }
    public void setLong(int i, long v) throws SQLException { set(i, v); }
    public void setFloat(int i, float v) throws SQLException { set(i, (double) v); }
    public void setDouble(int i, double v) throws SQLException { set(i, v); }
    public void setBigDecimal(int i, BigDecimal v) throws SQLException { set(i, v == null ? null : v.toPlainString()); }
    public void setString(int i, String v) throws SQLException { set(i, v); }
    public void setNString(int i, String v) throws SQLException { set(i, v); }
    public void setBytes(int i, byte[] v) throws SQLException { set(i, v); }
    public void setDate(int i, Date v) throws SQLException { set(i, v == null ? null : v.toString()); }
    public void setTime(int i, Time v) throws SQLException { set(i, v == null ? null : v.toString()); }
    public void setTimestamp(int i, Timestamp v) throws SQLException { set(i, v == null ? null : v.toString()); }
    public void setDate(int i, Date v, Calendar cal) throws SQLException { setDate(i, v); }
    public void setTime(int i, Time v, Calendar cal) throws SQLException { setTime(i, v); }
    public void setTimestamp(int i, Timestamp v, Calendar cal) throws SQLException { setTimestamp(i, v); }

    public void setObject(int i, Object v) throws SQLException {
        if (v == null) set(i, null);
        else if (v instanceof String || v instanceof byte[]) set(i, v);
        else if (v instanceof Boolean) setBoolean(i, (Boolean) v);
        else if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) set(i, ((Number) v).longValue());
        else if (v instanceof Double || v instanceof Float) set(i, ((Number) v).doubleValue());
        else if (v instanceof BigDecimal) setBigDecimal(i, (BigDecimal) v);
        else if (v instanceof Date) setDate(i, (Date) v);
        else if (v instanceof Time) setTime(i, (Time) v);
        else if (v instanceof Timestamp) setTimestamp(i, (Timestamp) v);
        else if (v instanceof java.util.Date) set(i, new Timestamp(((java.util.Date) v).getTime()).toString());
        else set(i, v.toString());
    }

    public void setObject(int i, Object v, int targetSqlType) throws SQLException { setObject(i, v); }
    public void setObject(int i, Object v, int targetSqlType, int scaleOrLength) throws SQLException { setObject(i, v); }
}
