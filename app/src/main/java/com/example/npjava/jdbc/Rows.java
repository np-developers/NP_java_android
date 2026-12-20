package com.example.npjava.jdbc;

import android.database.Cursor;

import java.util.List;

/** Random access row source behind a ResultSet (a real SQLite cursor or an in-memory table). */
interface Rows {
    int NULL = 0, INTEGER = 1, FLOAT = 2, TEXT = 3, BLOB = 4;

    int columnCount();

    String columnName(int col);

    int size();

    /** Java value: null, Long, Double, String or byte[]. */
    Object get(int row, int col);

    /** One of NULL / INTEGER / FLOAT / TEXT / BLOB. */
    int typeOf(int row, int col);

    void close();

    final class OfCursor implements Rows {
        private final Cursor c;
        private final String[] names;
        private final int count;

        OfCursor(Cursor c) {
            this.c = c;
            this.names = c.getColumnNames();
            this.count = c.getCount();
        }

        @Override public int columnCount() { return names.length; }
        @Override public String columnName(int col) { return names[col]; }
        @Override public int size() { return count; }

        @Override
        public Object get(int row, int col) {
            if (!c.moveToPosition(row)) return null;
            switch (c.getType(col)) {
                case Cursor.FIELD_TYPE_NULL: return null;
                case Cursor.FIELD_TYPE_INTEGER: return c.getLong(col);
                case Cursor.FIELD_TYPE_FLOAT: return c.getDouble(col);
                case Cursor.FIELD_TYPE_BLOB: return c.getBlob(col);
                default: return c.getString(col);
            }
        }

        @Override
        public int typeOf(int row, int col) {
            if (!c.moveToPosition(row)) return NULL;
            switch (c.getType(col)) {
                case Cursor.FIELD_TYPE_INTEGER: return INTEGER;
                case Cursor.FIELD_TYPE_FLOAT: return FLOAT;
                case Cursor.FIELD_TYPE_BLOB: return BLOB;
                case Cursor.FIELD_TYPE_STRING: return TEXT;
                default: return NULL;
            }
        }

        @Override public void close() { try { c.close(); } catch (Throwable ignored) {} }
    }

    final class OfList implements Rows {
        private final String[] names;
        private final List<Object[]> data;

        OfList(String[] names, List<Object[]> data) {
            this.names = names;
            this.data = data;
        }

        @Override public int columnCount() { return names.length; }
        @Override public String columnName(int col) { return names[col]; }
        @Override public int size() { return data.size(); }

        @Override
        public Object get(int row, int col) {
            if (row < 0 || row >= data.size()) return null;
            return data.get(row)[col];
        }

        @Override
        public int typeOf(int row, int col) {
            Object v = get(row, col);
            if (v == null) return NULL;
            if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Boolean) return INTEGER;
            if (v instanceof Double || v instanceof Float) return FLOAT;
            if (v instanceof byte[]) return BLOB;
            return TEXT;
        }

        @Override public void close() {}
    }
}
