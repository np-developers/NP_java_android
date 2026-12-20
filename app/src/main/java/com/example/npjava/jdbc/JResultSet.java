package com.example.npjava.jdbc;

import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.util.Calendar;

/**
 * Read-only, scrollable ResultSet over a {@link Rows}. Exposed to user code through {@link JdbcProxy}.
 * Column indexes are 1 based as in JDBC; internally everything is 0 based.
 */
public class JResultSet {

    private final Rows rows;
    private final int size;
    private Statement statement;
    private int pos = -1;
    private boolean closed;
    private boolean wasNull;
    private int fetchSize;
    private ResultSetMetaData metaData;

    JResultSet(Rows rows, int maxRows) {
        this.rows = rows;
        int n = rows.size();
        this.size = (maxRows > 0 && maxRows < n) ? maxRows : n;
    }

    void setStatement(Statement st) {
        this.statement = st;
    }

    // ---------------------------------------------------------------- navigation

    private void open() throws SQLException {
        if (closed) throw new SQLException("ResultSet is closed");
    }

    private void row() throws SQLException {
        open();
        if (pos < 0 || pos >= size) throw new SQLException("No current row (call next() first)");
    }

    public boolean next() throws SQLException {
        open();
        if (pos < size) pos++;
        return pos < size;
    }

    public boolean previous() throws SQLException {
        open();
        if (pos >= 0) pos--;
        return pos >= 0 && pos < size;
    }

    public boolean first() throws SQLException {
        open();
        if (size == 0) return false;
        pos = 0;
        return true;
    }

    public boolean last() throws SQLException {
        open();
        if (size == 0) return false;
        pos = size - 1;
        return true;
    }

    public void beforeFirst() throws SQLException { open(); pos = -1; }
    public void afterLast() throws SQLException { open(); pos = size; }

    public boolean absolute(int n) throws SQLException {
        open();
        if (n > 0) pos = Math.min(n - 1, size);
        else if (n < 0) pos = Math.max(size + n, -1);
        else pos = -1;
        return pos >= 0 && pos < size;
    }

    public boolean relative(int n) throws SQLException {
        open();
        pos = Math.max(-1, Math.min(size, pos + n));
        return pos >= 0 && pos < size;
    }

    public int getRow() throws SQLException {
        open();
        return (pos >= 0 && pos < size) ? pos + 1 : 0;
    }

    public boolean isBeforeFirst() throws SQLException { open(); return size > 0 && pos < 0; }
    public boolean isAfterLast() throws SQLException { open(); return size > 0 && pos >= size; }
    public boolean isFirst() throws SQLException { open(); return size > 0 && pos == 0; }
    public boolean isLast() throws SQLException { open(); return size > 0 && pos == size - 1; }

    public void close() {
        if (closed) return;
        closed = true;
        rows.close();
    }

    public boolean isClosed() { return closed; }
    public boolean wasNull() throws SQLException { open(); return wasNull; }
    public Statement getStatement() { return statement; }
    public int getType() { return ResultSet.TYPE_SCROLL_INSENSITIVE; }
    public int getConcurrency() { return ResultSet.CONCUR_READ_ONLY; }
    public int getHoldability() { return ResultSet.CLOSE_CURSORS_AT_COMMIT; }
    public int getFetchSize() { return fetchSize; }
    public void setFetchSize(int n) { fetchSize = n; }
    public int getFetchDirection() { return ResultSet.FETCH_FORWARD; }
    public void setFetchDirection(int d) {}
    public SQLWarning getWarnings() { return null; }
    public void clearWarnings() {}

    public ResultSetMetaData getMetaData() throws SQLException {
        open();
        if (metaData == null) metaData = JdbcProxy.wrap(ResultSetMetaData.class, new JResultSetMetaData(rows));
        return metaData;
    }

    public int findColumn(String label) throws SQLException {
        open();
        for (int i = 0; i < rows.columnCount(); i++) {
            if (rows.columnName(i).equalsIgnoreCase(label)) return i + 1;
        }
        throw new SQLException("No such column: '" + label + "'");
    }

    // ---------------------------------------------------------------- raw access

    private Object raw(int col) throws SQLException {
        row();
        if (col < 1 || col > rows.columnCount()) throw new SQLException("Column index out of range: " + col);
        Object v = rows.get(pos, col - 1);
        wasNull = (v == null);
        return v;
    }

    private static String text(Object v) {
        if (v == null) return null;
        if (v instanceof byte[]) {
            try {
                return new String((byte[]) v, "UTF-8");
            } catch (UnsupportedEncodingException e) {
                return new String((byte[]) v);
            }
        }
        return String.valueOf(v);
    }

    private static SQLException cannot(Object v, String target) {
        return new SQLException("Cannot convert '" + text(v) + "' to " + target);
    }

    /** A purely numeric text value in a date/time column is treated as epoch milliseconds. */
    private static boolean isEpoch(String s) {
        if (s.isEmpty()) return false;
        int i = s.charAt(0) == '-' ? 1 : 0;
        if (i == s.length()) return false;
        for (; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return s.length() > 8; // "2024" or "20240305" are not timestamps
    }

    private static long toLong(Object v) throws SQLException {
        if (v == null) return 0;
        if (v instanceof Number) return ((Number) v).longValue();
        String s = text(v).trim();
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            try {
                return (long) Double.parseDouble(s);
            } catch (NumberFormatException e2) {
                throw cannot(v, "a number");
            }
        }
    }

    private static double toDouble(Object v) throws SQLException {
        if (v == null) return 0;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try {
            return Double.parseDouble(text(v).trim());
        } catch (NumberFormatException e) {
            throw cannot(v, "a number");
        }
    }

    // ---------------------------------------------------------------- getters by index

    public String getString(int c) throws SQLException { return text(raw(c)); }
    public String getNString(int c) throws SQLException { return text(raw(c)); }
    public Object getObject(int c) throws SQLException { return raw(c); }

    public boolean getBoolean(int c) throws SQLException {
        Object v = raw(c);
        if (v == null) return false;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        String s = text(v).trim();
        return s.equalsIgnoreCase("true") || s.equalsIgnoreCase("t") || s.equalsIgnoreCase("yes")
                || s.equalsIgnoreCase("y") || s.equals("1");
    }

    public byte getByte(int c) throws SQLException { return (byte) toLong(raw(c)); }
    public short getShort(int c) throws SQLException { return (short) toLong(raw(c)); }
    public int getInt(int c) throws SQLException { return (int) toLong(raw(c)); }
    public long getLong(int c) throws SQLException { return toLong(raw(c)); }
    public float getFloat(int c) throws SQLException { return (float) toDouble(raw(c)); }
    public double getDouble(int c) throws SQLException { return toDouble(raw(c)); }

    public BigDecimal getBigDecimal(int c) throws SQLException {
        Object v = raw(c);
        if (v == null) return null;
        if (v instanceof Long) return BigDecimal.valueOf((Long) v);
        if (v instanceof Double) return BigDecimal.valueOf((Double) v);
        try {
            return new BigDecimal(text(v).trim());
        } catch (NumberFormatException e) {
            throw cannot(v, "BigDecimal");
        }
    }

    public BigDecimal getBigDecimal(int c, int scale) throws SQLException {
        BigDecimal b = getBigDecimal(c);
        return b == null ? null : b.setScale(scale, java.math.RoundingMode.HALF_UP);
    }

    public byte[] getBytes(int c) throws SQLException {
        Object v = raw(c);
        if (v == null) return null;
        if (v instanceof byte[]) return (byte[]) v;
        try {
            return text(v).getBytes("UTF-8");
        } catch (UnsupportedEncodingException e) {
            return text(v).getBytes();
        }
    }

    public Date getDate(int c) throws SQLException {
        Object v = raw(c);
        if (v == null) return null;
        if (v instanceof Number) return new Date(((Number) v).longValue());
        String s = text(v).trim();
        if (isEpoch(s)) return new Date(Long.parseLong(s));
        try {
            return Date.valueOf(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (IllegalArgumentException e) {
            throw cannot(v, "Date (expected yyyy-MM-dd)");
        }
    }

    public Time getTime(int c) throws SQLException {
        Object v = raw(c);
        if (v == null) return null;
        if (v instanceof Number) return new Time(((Number) v).longValue());
        String s = text(v).trim();
        if (isEpoch(s)) return new Time(Long.parseLong(s));
        try {
            int sp = Math.max(s.indexOf(' '), s.indexOf('T'));
            return Time.valueOf(sp >= 0 ? s.substring(sp + 1, Math.min(s.length(), sp + 9)) : s);
        } catch (IllegalArgumentException e) {
            throw cannot(v, "Time (expected HH:mm:ss)");
        }
    }

    public Timestamp getTimestamp(int c) throws SQLException {
        Object v = raw(c);
        if (v == null) return null;
        if (v instanceof Number) return new Timestamp(((Number) v).longValue());
        String s = text(v).trim().replace('T', ' ');
        if (isEpoch(s)) return new Timestamp(Long.parseLong(s));
        try {
            if (s.length() == 10) s = s + " 00:00:00";
            return Timestamp.valueOf(s);
        } catch (IllegalArgumentException e) {
            throw cannot(v, "Timestamp (expected yyyy-MM-dd HH:mm:ss)");
        }
    }

    public Date getDate(int c, Calendar cal) throws SQLException { return getDate(c); }
    public Time getTime(int c, Calendar cal) throws SQLException { return getTime(c); }
    public Timestamp getTimestamp(int c, Calendar cal) throws SQLException { return getTimestamp(c); }

    @SuppressWarnings("unchecked")
    public <T> T getObject(int c, Class<T> type) throws SQLException {
        if (type == String.class) return (T) getString(c);
        if (type == Integer.class) { int v = getInt(c); return wasNull ? null : (T) Integer.valueOf(v); }
        if (type == Long.class) { long v = getLong(c); return wasNull ? null : (T) Long.valueOf(v); }
        if (type == Short.class) { short v = getShort(c); return wasNull ? null : (T) Short.valueOf(v); }
        if (type == Byte.class) { byte v = getByte(c); return wasNull ? null : (T) Byte.valueOf(v); }
        if (type == Double.class) { double v = getDouble(c); return wasNull ? null : (T) Double.valueOf(v); }
        if (type == Float.class) { float v = getFloat(c); return wasNull ? null : (T) Float.valueOf(v); }
        if (type == Boolean.class) { boolean v = getBoolean(c); return wasNull ? null : (T) Boolean.valueOf(v); }
        if (type == BigDecimal.class) return (T) getBigDecimal(c);
        if (type == byte[].class) return (T) getBytes(c);
        if (type == Date.class) return (T) getDate(c);
        if (type == Time.class) return (T) getTime(c);
        if (type == Timestamp.class) return (T) getTimestamp(c);
        Object v = raw(c);
        if (v == null || type.isInstance(v)) return (T) v;
        throw cannot(v, type.getName());
    }

    // ---------------------------------------------------------------- getters by label

    public String getString(String l) throws SQLException { return getString(findColumn(l)); }
    public String getNString(String l) throws SQLException { return getNString(findColumn(l)); }
    public Object getObject(String l) throws SQLException { return getObject(findColumn(l)); }
    public boolean getBoolean(String l) throws SQLException { return getBoolean(findColumn(l)); }
    public byte getByte(String l) throws SQLException { return getByte(findColumn(l)); }
    public short getShort(String l) throws SQLException { return getShort(findColumn(l)); }
    public int getInt(String l) throws SQLException { return getInt(findColumn(l)); }
    public long getLong(String l) throws SQLException { return getLong(findColumn(l)); }
    public float getFloat(String l) throws SQLException { return getFloat(findColumn(l)); }
    public double getDouble(String l) throws SQLException { return getDouble(findColumn(l)); }
    public BigDecimal getBigDecimal(String l) throws SQLException { return getBigDecimal(findColumn(l)); }
    public BigDecimal getBigDecimal(String l, int scale) throws SQLException { return getBigDecimal(findColumn(l), scale); }
    public byte[] getBytes(String l) throws SQLException { return getBytes(findColumn(l)); }
    public Date getDate(String l) throws SQLException { return getDate(findColumn(l)); }
    public Time getTime(String l) throws SQLException { return getTime(findColumn(l)); }
    public Timestamp getTimestamp(String l) throws SQLException { return getTimestamp(findColumn(l)); }
    public Date getDate(String l, Calendar cal) throws SQLException { return getDate(findColumn(l)); }
    public Time getTime(String l, Calendar cal) throws SQLException { return getTime(findColumn(l)); }
    public Timestamp getTimestamp(String l, Calendar cal) throws SQLException { return getTimestamp(findColumn(l)); }
    public <T> T getObject(String l, Class<T> type) throws SQLException { return getObject(findColumn(l), type); }
}
