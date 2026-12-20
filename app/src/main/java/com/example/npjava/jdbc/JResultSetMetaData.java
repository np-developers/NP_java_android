package com.example.npjava.jdbc;

import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;

public class JResultSetMetaData {

    private final Rows rows;

    JResultSetMetaData(Rows rows) {
        this.rows = rows;
    }

    private int check(int column) throws SQLException {
        if (column < 1 || column > rows.columnCount()) {
            throw new SQLException("Column index out of range: " + column);
        }
        return column - 1;
    }

    /** SQLite is dynamically typed: the type is taken from the first row (or NULL when empty). */
    private int storageType(int column) {
        if (rows.size() == 0) return Rows.NULL;
        return rows.typeOf(0, column - 1);
    }

    public int getColumnCount() { return rows.columnCount(); }
    public String getColumnName(int column) throws SQLException { return rows.columnName(check(column)); }
    public String getColumnLabel(int column) throws SQLException { return rows.columnName(check(column)); }
    public String getCatalogName(int column) { return ""; }
    public String getSchemaName(int column) { return ""; }
    public String getTableName(int column) { return ""; }

    public int getColumnType(int column) throws SQLException {
        check(column);
        switch (storageType(column)) {
            case Rows.INTEGER: return Types.INTEGER;
            case Rows.FLOAT: return Types.DOUBLE;
            case Rows.BLOB: return Types.BLOB;
            case Rows.TEXT: return Types.VARCHAR;
            default: return Types.NULL;
        }
    }

    public String getColumnTypeName(int column) throws SQLException {
        check(column);
        switch (storageType(column)) {
            case Rows.INTEGER: return "INTEGER";
            case Rows.FLOAT: return "REAL";
            case Rows.BLOB: return "BLOB";
            case Rows.TEXT: return "TEXT";
            default: return "NULL";
        }
    }

    public String getColumnClassName(int column) throws SQLException {
        check(column);
        switch (storageType(column)) {
            case Rows.INTEGER: return Long.class.getName();
            case Rows.FLOAT: return Double.class.getName();
            case Rows.BLOB: return byte[].class.getName();
            case Rows.TEXT: return String.class.getName();
            default: return Object.class.getName();
        }
    }

    public int getColumnDisplaySize(int column) { return 80; }
    public int getPrecision(int column) { return 0; }
    public int getScale(int column) { return 0; }
    public int isNullable(int column) { return ResultSetMetaData.columnNullableUnknown; }
    public boolean isAutoIncrement(int column) { return false; }
    public boolean isCaseSensitive(int column) { return true; }
    public boolean isSearchable(int column) { return true; }
    public boolean isCurrency(int column) { return false; }
    public boolean isSigned(int column) throws SQLException {
        check(column);
        int t = storageType(column);
        return t == Rows.INTEGER || t == Rows.FLOAT;
    }
    public boolean isReadOnly(int column) { return false; }
    public boolean isWritable(int column) { return true; }
    public boolean isDefinitelyWritable(int column) { return false; }
}
