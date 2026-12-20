package com.example.npjava;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDoneException;
import android.database.sqlite.SQLiteException;
import android.database.sqlite.SQLiteProgram;
import android.database.sqlite.SQLiteStatement;

import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything the Database Manager does to a SQLite file. All methods block, so call them off the UI thread.
 * Errors are reported as unchecked exceptions (SQLiteException / IllegalArgumentException) whose message
 * is suitable for showing to the user.
 */
public class DbEngine implements Closeable {

    // ------------------------------------------------------------------ data classes

    public static class Col {
        public int cid;
        public String name;
        public String type = "";
        public boolean notNull;
        public String dflt;
        public int pk; // 0 = not part of the primary key, otherwise position in the key (1-based)
    }

    public static class Meta {
        public String name;
        public String type; // "table" or "view"
        public String sql;
        public boolean hasRowid;
        public List<Col> cols = new ArrayList<>();
        public List<String> pkCols = new ArrayList<>();

        public boolean isView() { return "view".equals(type); }

        public Col col(String n) {
            for (Col c : cols) if (c.name.equals(n)) return c;
            return null;
        }
    }

    public static class ObjInfo {
        public String name;
        public String type;
        public long rows = -1;
        public int cols;

        public boolean isView() { return "view".equals(type); }
    }

    public static class IndexInfo {
        public String name;
        public boolean unique;
        public String origin = "c"; // c = CREATE INDEX, u = UNIQUE constraint, pk = PRIMARY KEY
        public List<String> cols = new ArrayList<>();

        public boolean isAuto() { return !"c".equals(origin) || name.startsWith("sqlite_autoindex"); }
    }

    public static class FkInfo {
        public int id;
        public String table, from, to, onUpdate, onDelete;
    }

    public static class Page {
        public List<String> cols = new ArrayList<>();
        public List<Object[]> rows = new ArrayList<>();
        public List<Long> rowIds = new ArrayList<>();
    }

    public static class Result {
        public boolean isQuery;
        public List<String> cols = new ArrayList<>();
        public List<Object[]> rows = new ArrayList<>();
        public int affected = -1; // rows changed by INSERT / UPDATE / DELETE, -1 otherwise
        public long ms;
        public boolean truncated;
    }

    public static class ColDef {
        public String oldName;          // existing column this definition replaces (null = new column)
        public String name = "";
        public String type = "TEXT";
        public boolean pk, autoInc, notNull, unique;
        public int pkOrder;             // position inside a composite key (0 = use column order)
        public String dflt = "";
        public String check = "";       // optional column CHECK expression
        public String collate = "";     // optional COLLATE (kept when a table is rebuilt)
        public String fkTable = "";     // optional FOREIGN KEY: referenced table, column and ON DELETE action
        public String fkColumn = "";
        public String fkOnDelete = "";
        public String fkOnUpdate = "";  // kept when a table is rebuilt

        public ColDef copy() {
            ColDef c = new ColDef();
            c.oldName = oldName; c.name = name; c.type = type; c.pk = pk; c.autoInc = autoInc; c.notNull = notNull;
            c.unique = unique; c.pkOrder = pkOrder; c.dflt = dflt; c.check = check;
            c.fkTable = fkTable; c.fkColumn = fkColumn; c.fkOnDelete = fkOnDelete;
            c.fkOnUpdate = fkOnUpdate; c.collate = collate;
            return c;
        }
    }

    /** A constraint that belongs to the table, not to one column (multi-column UNIQUE / FOREIGN KEY, CHECK). */
    public static class TableConstraint {
        public String kind;  // CHECK, UNIQUE, FOREIGN KEY
        public String text;  // full SQL text, also the identity used to remove it
        public List<String> cols = new ArrayList<>();     // UNIQUE / FOREIGN KEY columns of this table
        public String check;                              // CHECK expression
        public String refTable, onDelete, onUpdate;       // FOREIGN KEY target
        public List<String> refCols = new ArrayList<>();
    }

    public static class Change {
        public final String col;
        public final Object value;

        public Change(String col, Object value) {
            this.col = col;
            this.value = value;
        }
    }

    // ------------------------------------------------------------------ open / close

    public final File file;
    private final SQLiteDatabase db;

    public DbEngine(File file) {
        this.file = file;
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        // NO_LOCALIZED_COLLATORS stops Android from adding its private android_metadata table to the file.
        db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
        // Rollback journal instead of WAL: no -wal/-shm side files, safe on shared storage.
        db.disableWriteAheadLogging();
        installDual(db);
    }

    /**
     * Oracle style DUAL (one row, column DUMMY = 'X') so that "SELECT 1 FROM dual" works.
     * It is a TEMP view: it exists only for this connection and is never written to the database file.
     */
    public static void installDual(SQLiteDatabase db) {
        try {
            Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE lower(name) = 'dual'", null);
            boolean userHasOne;
            try {
                userHasOne = c.moveToFirst();
            } finally {
                c.close();
            }
            if (!userHasOne) db.execSQL("CREATE TEMP VIEW IF NOT EXISTS dual AS SELECT 'X' AS dummy");
        } catch (RuntimeException ignored) {
            // read-only or odd file: DUAL is a convenience only
        }
    }

    /** Tables Android/SQLite create for themselves; never shown as user tables. */
    public static boolean isInternalTable(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.startsWith("sqlite_") || n.equals("android_metadata");
    }

    @Override
    public void close() {
        try {
            if (db.inTransaction()) db.endTransaction();
        } catch (RuntimeException ignored) {
        }
        try {
            db.close();
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * execSQL for statements without a result. Savepoint statements go through the query path because
     * Android 8.x (API 26-27) treats "ROLLBACK TO x" like a plain ROLLBACK when it is sent through execSQL.
     */
    public static void execSafe(SQLiteDatabase db, String sql) {
        String kw = SqlUtil.firstKeyword(sql);
        if (kw.equals("SAVEPOINT") || kw.equals("RELEASE") || (kw.equals("ROLLBACK") && sql.toUpperCase(Locale.ROOT).contains(" TO "))) {
            SQLiteStatement st = db.compileStatement(sql);
            try {
                st.simpleQueryForLong(); // statements without rows end with SQLiteDoneException
            } catch (SQLiteDoneException expected) {
                // statement ran fine
            } finally {
                st.close();
            }
            return;
        }
        db.execSQL(sql);
    }

    // ------------------------------------------------------------------ helpers

    private static String q(String id) {
        return SqlUtil.quoteId(id);
    }

    private static Object cell(Cursor c, int i) {
        switch (c.getType(i)) {
            case Cursor.FIELD_TYPE_NULL: return null;
            case Cursor.FIELD_TYPE_INTEGER: return c.getLong(i);
            case Cursor.FIELD_TYPE_FLOAT: return c.getDouble(i);
            case Cursor.FIELD_TYPE_BLOB: return c.getBlob(i);
            default: return c.getString(i);
        }
    }

    private static void bind(SQLiteProgram p, int index, Object v) {
        if (v == null) p.bindNull(index);
        else if (v instanceof byte[]) p.bindBlob(index, (byte[]) v);
        else if (v instanceof Long || v instanceof Integer) p.bindLong(index, ((Number) v).longValue());
        else if (v instanceof Double || v instanceof Float) p.bindDouble(index, ((Number) v).doubleValue());
        else p.bindString(index, v.toString());
    }

    private long scalarLong(String sql) {
        Cursor c = db.rawQuery(sql, null);
        try {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } finally {
            c.close();
        }
    }

    // ------------------------------------------------------------------ schema

    public String sqliteVersion() {
        Cursor c = db.rawQuery("SELECT sqlite_version()", null);
        try {
            return c.moveToFirst() ? c.getString(0) : "?";
        } finally {
            c.close();
        }
    }

    /** Tables and views (internal sqlite_* tables hidden), with row and column counts. */
    public List<ObjInfo> listObjects() {
        List<ObjInfo> out = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT name, type FROM sqlite_master WHERE type IN ('table','view') "
                + "AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' AND name <> 'android_metadata' ORDER BY type, name COLLATE NOCASE", null);
        try {
            while (c.moveToNext()) {
                ObjInfo o = new ObjInfo();
                o.name = c.getString(0);
                o.type = c.getString(1);
                out.add(o);
            }
        } finally {
            c.close();
        }
        for (ObjInfo o : out) {
            try {
                o.rows = scalarLong("SELECT COUNT(*) FROM " + q(o.name));
            } catch (RuntimeException e) {
                o.rows = -1;
            }
            try {
                o.cols = tableInfo(o.name).size();
            } catch (RuntimeException e) {
                o.cols = 0;
            }
        }
        return out;
    }

    private List<Col> tableInfo(String table) {
        List<Col> cols = new ArrayList<>();
        Cursor c = db.rawQuery("PRAGMA table_info(" + q(table) + ")", null);
        try {
            while (c.moveToNext()) {
                Col col = new Col();
                col.cid = c.getInt(0);
                col.name = c.getString(1);
                col.type = c.isNull(2) ? "" : c.getString(2);
                col.notNull = c.getInt(3) != 0;
                col.dflt = c.isNull(4) ? null : c.getString(4);
                col.pk = c.getInt(5);
                cols.add(col);
            }
        } finally {
            c.close();
        }
        return cols;
    }

    private static final Pattern WITHOUT_ROWID = Pattern.compile("(?is)\\bWITHOUT\\s+ROWID\\b");

    public Meta meta(String name) {
        Meta m = new Meta();
        Cursor c = db.rawQuery("SELECT type, sql FROM sqlite_master WHERE name = ? AND type IN ('table','view')", new String[]{name});
        try {
            if (!c.moveToFirst()) throw new IllegalArgumentException("No such table or view: " + name);
            m.type = c.getString(0);
            m.sql = c.isNull(1) ? "" : c.getString(1);
        } finally {
            c.close();
        }
        m.name = name;
        m.cols = tableInfo(name);
        m.hasRowid = !m.isView() && !WITHOUT_ROWID.matcher(m.sql).find();
        List<Col> pks = new ArrayList<>();
        for (Col col : m.cols) if (col.pk > 0) pks.add(col);
        pks.sort((a, b) -> Integer.compare(a.pk, b.pk));
        for (Col col : pks) m.pkCols.add(col.name);
        return m;
    }

    public List<IndexInfo> indexes(String table) {
        List<IndexInfo> out = new ArrayList<>();
        Cursor c = db.rawQuery("PRAGMA index_list(" + q(table) + ")", null);
        try {
            int origin = c.getColumnIndex("origin");
            while (c.moveToNext()) {
                IndexInfo ix = new IndexInfo();
                ix.name = c.getString(c.getColumnIndex("name"));
                ix.unique = c.getInt(c.getColumnIndex("unique")) != 0;
                if (origin >= 0 && !c.isNull(origin)) ix.origin = c.getString(origin);
                out.add(ix);
            }
        } finally {
            c.close();
        }
        for (IndexInfo ix : out) {
            Cursor ic = db.rawQuery("PRAGMA index_info(" + q(ix.name) + ")", null);
            try {
                while (ic.moveToNext()) ix.cols.add(ic.isNull(2) ? "(expr)" : ic.getString(2));
            } finally {
                ic.close();
            }
        }
        return out;
    }

    public List<FkInfo> foreignKeys(String table) {
        List<FkInfo> out = new ArrayList<>();
        Cursor c = db.rawQuery("PRAGMA foreign_key_list(" + q(table) + ")", null);
        try {
            while (c.moveToNext()) {
                FkInfo fk = new FkInfo();
                fk.id = c.getInt(c.getColumnIndex("id"));
                fk.table = c.getString(c.getColumnIndex("table"));
                fk.from = c.getString(c.getColumnIndex("from"));
                int to = c.getColumnIndex("to");
                fk.to = (to >= 0 && !c.isNull(to)) ? c.getString(to) : "";
                fk.onUpdate = c.getString(c.getColumnIndex("on_update"));
                fk.onDelete = c.getString(c.getColumnIndex("on_delete"));
                out.add(fk);
            }
        } finally {
            c.close();
        }
        return out;
    }

    // ------------------------------------------------------------------ browsing rows

    private static String whereClause(String where) {
        return (where == null || where.trim().isEmpty()) ? "" : " WHERE " + where.trim();
    }

    public long count(String table, String where) {
        return scalarLong("SELECT COUNT(*) FROM " + q(table) + whereClause(where));
    }

    /** One page of rows. orderCol may be null. */
    public Page page(Meta m, String where, String orderCol, boolean asc, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT ");
        if (m.hasRowid) sql.append("rowid AS \"__np_rid\", ");
        sql.append("* FROM ").append(q(m.name)).append(whereClause(where));
        if (orderCol != null && m.col(orderCol) != null) {
            sql.append(" ORDER BY ").append(q(orderCol)).append(asc ? " ASC" : " DESC");
        }
        sql.append(" LIMIT ").append(limit).append(" OFFSET ").append(offset);

        Page p = new Page();
        Cursor c = db.rawQuery(sql.toString(), null);
        try {
            String[] names = c.getColumnNames();
            int first = m.hasRowid ? 1 : 0;
            for (int i = first; i < names.length; i++) p.cols.add(names[i]);
            while (c.moveToNext()) {
                Object[] row = new Object[names.length - first];
                for (int i = first; i < names.length; i++) row[i - first] = cell(c, i);
                p.rows.add(row);
                p.rowIds.add(m.hasRowid ? c.getLong(0) : null);
            }
        } finally {
            c.close();
        }
        return p;
    }

    // ------------------------------------------------------------------ running SQL

    /** Runs one statement. Queries are capped at maxRows rows. */
    public Result run(String sql, int maxRows) {
        Result r = new Result();
        String text = sql.trim();
        while (text.endsWith(";")) text = text.substring(0, text.length() - 1).trim();
        long t0 = System.nanoTime();
        try {
            if (SqlUtil.returnsRows(text)) {
                Cursor c = db.rawQuery(text, null);
                try {
                    c.getCount(); // executes the statement (needed for PRAGMA x=y style statements)
                    if (c.getColumnCount() > 0) {
                        r.isQuery = true;
                        String[] names = c.getColumnNames();
                        for (String n : names) r.cols.add(n);
                        while (c.moveToNext()) {
                            if (r.rows.size() >= maxRows) {
                                r.truncated = true;
                                break;
                            }
                            Object[] row = new Object[names.length];
                            for (int i = 0; i < names.length; i++) row[i] = cell(c, i);
                            r.rows.add(row);
                        }
                    }
                } finally {
                    c.close();
                }
            } else if (SqlUtil.isDml(text)) {
                SQLiteStatement st = db.compileStatement(text);
                try {
                    r.affected = st.executeUpdateDelete();
                } finally {
                    st.close();
                }
            } else {
                execSafe(db, text);
            }
        } finally {
            r.ms = (System.nanoTime() - t0) / 1_000_000L;
        }
        return r;
    }

    // ------------------------------------------------------------------ row editing

    /** Inserts a row with only the given columns (the rest take their defaults). Returns the new rowid. */
    public long insertRow(Meta m, List<Change> values) {
        if (m.isView()) throw new IllegalArgumentException("Views are read-only");
        String sql;
        if (values.isEmpty()) {
            sql = "INSERT INTO " + q(m.name) + " DEFAULT VALUES";
        } else {
            StringBuilder cols = new StringBuilder();
            StringBuilder marks = new StringBuilder();
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) { cols.append(", "); marks.append(", "); }
                cols.append(q(values.get(i).col));
                marks.append('?');
            }
            sql = "INSERT INTO " + q(m.name) + " (" + cols + ") VALUES (" + marks + ")";
        }
        SQLiteStatement st = db.compileStatement(sql);
        try {
            for (int i = 0; i < values.size(); i++) bind(st, i + 1, values.get(i).value);
            return st.executeInsert();
        } finally {
            st.close();
        }
    }

    /** WHERE clause + arguments that identify one row of a page. */
    private void rowKey(Meta m, Page page, int rowIdx, StringBuilder where, List<Object> args) {
        if (m.isView()) throw new IllegalArgumentException("Views are read-only");
        if (m.hasRowid) {
            where.append("rowid = ?");
            args.add(page.rowIds.get(rowIdx));
            return;
        }
        if (m.pkCols.isEmpty()) throw new IllegalStateException("This table has neither a rowid nor a primary key");
        Object[] row = page.rows.get(rowIdx);
        for (int i = 0; i < m.pkCols.size(); i++) {
            if (i > 0) where.append(" AND ");
            where.append(q(m.pkCols.get(i))).append(" = ?");
            args.add(row[page.cols.indexOf(m.pkCols.get(i))]);
        }
    }

    public int updateRow(Meta m, Page page, int rowIdx, List<Change> changes) {
        if (changes.isEmpty()) return 0;
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        StringBuilder set = new StringBuilder();
        for (int i = 0; i < changes.size(); i++) {
            if (i > 0) set.append(", ");
            set.append(q(changes.get(i).col)).append(" = ?");
            args.add(changes.get(i).value);
        }
        rowKey(m, page, rowIdx, where, args);
        return executeDml("UPDATE " + q(m.name) + " SET " + set + " WHERE " + where, args);
    }

    public int deleteRow(Meta m, Page page, int rowIdx) {
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        rowKey(m, page, rowIdx, where, args);
        return executeDml("DELETE FROM " + q(m.name) + " WHERE " + where, args);
    }

    private int executeDml(String sql, List<Object> args) {
        SQLiteStatement st = db.compileStatement(sql);
        try {
            for (int i = 0; i < args.size(); i++) bind(st, i + 1, args.get(i));
            return st.executeUpdateDelete();
        } finally {
            st.close();
        }
    }

    // ------------------------------------------------------------------ tables

    private static final String[] RESERVED_PREFIX = {"sqlite_"};

    private static void checkName(String name, String what) {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException(what + " name is empty");
        if (name.toLowerCase(Locale.ROOT).startsWith(RESERVED_PREFIX[0])) {
            throw new IllegalArgumentException(what + " names starting with \"sqlite_\" are reserved");
        }
    }

    /** Builds a CREATE TABLE statement; throws IllegalArgumentException with a readable message on bad input. */
    public static String buildCreateTable(String table, List<ColDef> defs) {
        return buildCreateTable(table, defs, new ArrayList<String>(), "");
    }

    /**
     * @param extras table level constraints appended after the columns (already valid SQL)
     * @param tail   text after the closing parenthesis, e.g. WITHOUT ROWID
     */
    public static String buildCreateTable(String table, List<ColDef> defs, List<String> extras, String tail) {
        checkName(table, "Table");
        if (defs.isEmpty()) throw new IllegalArgumentException("Add at least one column");

        Set<String> seen = new HashSet<>();
        int pkCount = 0;
        for (ColDef d : defs) {
            if (d.name == null || d.name.trim().isEmpty()) throw new IllegalArgumentException("A column has no name");
            if (!seen.add(d.name.trim().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Duplicate column name: " + d.name.trim());
            }
            if (d.pk) pkCount++;
            if (d.autoInc && !(d.pk && "INTEGER".equalsIgnoreCase(d.type.trim()))) {
                throw new IllegalArgumentException("AUTOINCREMENT needs an INTEGER PRIMARY KEY column (" + d.name.trim() + ")");
            }
            if (d.autoInc && pkCount > 1) {
                throw new IllegalArgumentException("AUTOINCREMENT cannot be used with a composite primary key");
            }
        }
        boolean inlinePk = pkCount == 1;
        for (ColDef d : defs) {
            if (d.autoInc && !inlinePk) {
                throw new IllegalArgumentException("AUTOINCREMENT cannot be used with a composite primary key");
            }
        }

        List<String> lines = new ArrayList<>();
        List<ColDef> pkDefs = new ArrayList<>();
        for (ColDef d : defs) {
            StringBuilder sb = new StringBuilder("  ").append(q(d.name.trim()));
            String type = d.type == null ? "" : d.type.trim();
            if (!type.isEmpty()) sb.append(' ').append(type);
            if (d.collate != null && !d.collate.trim().isEmpty()) {
                String col = d.collate.trim();
                sb.append(" COLLATE ").append(col.matches("[A-Za-z0-9_]+") ? col : q(col));
            }
            if (d.pk) {
                pkDefs.add(d);
                if (inlinePk) {
                    sb.append(" PRIMARY KEY");
                    if (d.autoInc) sb.append(" AUTOINCREMENT");
                }
            }
            if (d.notNull && !(d.pk && inlinePk && "INTEGER".equalsIgnoreCase(type))) sb.append(" NOT NULL");
            if (d.unique && !d.pk) sb.append(" UNIQUE");
            if (d.dflt != null && !d.dflt.trim().isEmpty()) sb.append(" DEFAULT ").append(defaultExpr(d.dflt));
            if (d.check != null && !d.check.trim().isEmpty()) sb.append(" CHECK (").append(d.check.trim()).append(')');
            if (d.fkTable != null && !d.fkTable.trim().isEmpty()) {
                sb.append(" REFERENCES ").append(q(d.fkTable.trim()));
                if (d.fkColumn != null && !d.fkColumn.trim().isEmpty()) sb.append(" (").append(q(d.fkColumn.trim())).append(')');
                String act = d.fkOnDelete == null ? "" : d.fkOnDelete.trim().toUpperCase(Locale.ROOT);
                if (!act.isEmpty() && !act.equals("NO ACTION")) sb.append(" ON DELETE ").append(act);
                String upd = d.fkOnUpdate == null ? "" : d.fkOnUpdate.trim().toUpperCase(Locale.ROOT);
                if (!upd.isEmpty() && !upd.equals("NO ACTION")) sb.append(" ON UPDATE ").append(upd);
            }
            lines.add(sb.toString());
        }
        if (pkDefs.size() > 1) {
            boolean ordered = true;
            for (ColDef d : pkDefs) if (d.pkOrder <= 0) ordered = false;
            if (ordered) pkDefs.sort((x, y) -> Integer.compare(x.pkOrder, y.pkOrder));
            StringBuilder pk = new StringBuilder("  PRIMARY KEY (");
            for (int i = 0; i < pkDefs.size(); i++) {
                if (i > 0) pk.append(", ");
                pk.append(q(pkDefs.get(i).name.trim()));
            }
            lines.add(pk.append(')').toString());
        }
        for (String e : extras) lines.add("  " + e);

        StringBuilder sb = new StringBuilder("CREATE TABLE ").append(q(table.trim())).append(" (\n");
        for (int i = 0; i < lines.size(); i++) {
            sb.append(lines.get(i));
            if (i < lines.size() - 1) sb.append(',');
            sb.append('\n');
        }
        sb.append(')');
        if (tail != null && !tail.trim().isEmpty()) sb.append(' ').append(tail.trim());
        return sb.toString();
    }

    /** Wraps a user supplied default so that 0, 'abc', abc, "abc", x'AB' and CURRENT_TIMESTAMP all work. */
    private static String defaultExpr(String raw) {
        String s = raw.trim();
        if (s.matches("[+-]?\\d+(\\.\\d+)?([eE][+-]?\\d+)?") || s.matches("(?i)0x[0-9a-f]+")) return s;
        if (s.matches("(?is)x'[0-9a-f]*'")) return s;
        if (s.startsWith("'") || s.startsWith("(")) return s;
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            return SqlUtil.quoteLit(s.substring(1, s.length() - 1).replace("\"\"", "\""));
        }
        String up = s.toUpperCase(Locale.ROOT);
        if (up.equals("NULL") || up.equals("TRUE") || up.equals("FALSE") || up.startsWith("CURRENT_")) return up;
        return SqlUtil.quoteLit(s); // plain word => text default
    }

    public void createTable(String table, List<ColDef> defs) {
        db.execSQL(buildCreateTable(table, defs));
    }

    public void renameTable(String from, String to) {
        checkName(to, "Table");
        db.execSQL("ALTER TABLE " + q(from) + " RENAME TO " + q(to.trim()));
    }

    public void dropObject(String name, boolean view) {
        db.execSQL((view ? "DROP VIEW " : "DROP TABLE ") + q(name));
    }

    /** Deletes all rows and resets AUTOINCREMENT counters. */
    public void emptyTable(String table) {
        db.beginTransaction();
        try {
            db.execSQL("DELETE FROM " + q(table));
            try {
                db.execSQL("DELETE FROM sqlite_sequence WHERE name = " + SqlUtil.quoteLit(table));
            } catch (RuntimeException ignored) {
                // table has no AUTOINCREMENT => sqlite_sequence may not exist
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ------------------------------------------------------------------ columns

    public void addColumn(String table, ColDef d) {
        if (d.name == null || d.name.trim().isEmpty()) throw new IllegalArgumentException("Column name is empty");
        StringBuilder sb = new StringBuilder("ALTER TABLE ").append(q(table)).append(" ADD COLUMN ").append(q(d.name.trim()));
        if (d.type != null && !d.type.trim().isEmpty()) sb.append(' ').append(d.type.trim());
        boolean hasDefault = d.dflt != null && !d.dflt.trim().isEmpty();
        if (d.notNull) {
            if (!hasDefault) throw new IllegalArgumentException("A NOT NULL column added to an existing table needs a default value");
            sb.append(" NOT NULL");
        }
        if (hasDefault) sb.append(" DEFAULT ").append(defaultExpr(d.dflt));
        db.execSQL(sb.toString());
    }

    private static boolean isSyntaxError(RuntimeException e) {
        String msg = e.getMessage();
        return msg != null && msg.toLowerCase(Locale.ROOT).contains("syntax error");
    }

    /** @return true when the table had to be rebuilt because this SQLite is too old for RENAME COLUMN. */
    public boolean renameColumn(String table, String from, String to) {
        if (to == null || to.trim().isEmpty()) throw new IllegalArgumentException("Column name is empty");
        to = to.trim();
        try {
            db.execSQL("ALTER TABLE " + q(table) + " RENAME COLUMN " + q(from) + " TO " + q(to));
            return false;
        } catch (SQLiteException e) {
            if (!isSyntaxError(e)) throw e;
        }
        rebuild(table, from, to);
        return true;
    }

    /** @return true when the table had to be rebuilt because this SQLite is too old for DROP COLUMN. */
    public boolean dropColumn(String table, String column) {
        Meta m = meta(table);
        if (m.cols.size() <= 1) throw new IllegalArgumentException("Cannot drop the only column of a table");
        Col col = m.col(column);
        if (col != null && col.pk > 0) throw new IllegalArgumentException("Cannot drop a PRIMARY KEY column");
        try {
            db.execSQL("ALTER TABLE " + q(table) + " DROP COLUMN " + q(column));
            return false;
        } catch (SQLiteException e) {
            if (!isSyntaxError(e)) throw e;
        }
        rebuild(table, column, null);
        return true;
    }

    /** Column definitions of an existing table, ready to be edited and passed back to {@link #alterTable}. */
    public List<ColDef> describeColumns(String table) {
        Meta m = meta(table);
        boolean singlePk = m.pkCols.size() == 1;
        boolean auto = singlePk && Pattern.compile("(?i)\\bAUTOINCREMENT\\b").matcher(m.sql).find();
        Set<String> uniq = new HashSet<>();
        for (IndexInfo ix : indexes(table)) {
            if ("u".equals(ix.origin) && ix.cols.size() == 1) uniq.add(ix.cols.get(0));
        }
        Map<String, FkInfo> single = new HashMap<>();
        for (List<FkInfo> g : fkGroups(table).values()) {
            if (g.size() == 1) single.put(g.get(0).from, g.get(0));
        }
        java.util.Map<String, String> collations = SqlUtil.columnCollations(m.sql);
        List<ColDef> out = new ArrayList<>();
        for (Col c : m.cols) {
            ColDef d = new ColDef();
            String collation = collations.get(c.name.toLowerCase(Locale.ROOT));
            d.collate = collation == null ? "" : collation;
            d.oldName = c.name;
            d.name = c.name;
            d.type = c.type;
            d.pk = c.pk > 0;
            d.pkOrder = c.pk;
            d.autoInc = d.pk && auto;
            d.notNull = c.notNull;
            d.unique = !d.pk && uniq.contains(c.name);
            d.dflt = c.dflt == null ? "" : c.dflt;
            FkInfo fk = single.get(c.name);
            if (fk != null) {
                d.fkTable = fk.table;
                d.fkColumn = fk.to;
                d.fkOnDelete = fk.onDelete == null ? "" : fk.onDelete;
                d.fkOnUpdate = fk.onUpdate == null ? "" : fk.onUpdate;
            }
            out.add(d);
        }
        return out;
    }

    private Map<Integer, List<FkInfo>> fkGroups(String table) {
        Map<Integer, List<FkInfo>> groups = new LinkedHashMap<>();
        for (FkInfo fk : foreignKeys(table)) {
            List<FkInfo> g = groups.get(fk.id);
            if (g == null) {
                g = new ArrayList<>();
                groups.put(fk.id, g);
            }
            g.add(fk);
        }
        return groups;
    }

    private static String quotedList(List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(q(names.get(i)));
        }
        return sb.toString();
    }

    /** CHECK constraints, multi-column UNIQUE and multi-column FOREIGN KEY constraints of a table. */
    public List<TableConstraint> tableConstraints(String table) {
        Meta m = meta(table);
        List<TableConstraint> out = new ArrayList<>();
        for (String chk : SqlUtil.extractChecks(m.sql)) {
            TableConstraint t = new TableConstraint();
            t.kind = "CHECK";
            t.check = chk;
            t.text = "CHECK (" + chk + ")";
            out.add(t);
        }
        for (IndexInfo ix : indexes(table)) {
            if ("u".equals(ix.origin) && ix.cols.size() > 1) {
                TableConstraint t = new TableConstraint();
                t.kind = "UNIQUE";
                t.cols = ix.cols;
                t.text = "UNIQUE (" + quotedList(ix.cols) + ")";
                out.add(t);
            }
        }
        for (List<FkInfo> g : fkGroups(table).values()) {
            if (g.size() < 2) continue;
            TableConstraint t = new TableConstraint();
            t.kind = "FOREIGN KEY";
            t.refTable = g.get(0).table;
            t.onDelete = g.get(0).onDelete;
            t.onUpdate = g.get(0).onUpdate;
            for (FkInfo fk : g) {
                t.cols.add(fk.from);
                if (fk.to != null && !fk.to.isEmpty()) t.refCols.add(fk.to);
            }
            t.text = renderConstraint(t, new HashMap<String, String>());
            out.add(t);
        }
        return out;
    }

    private static String mapped(Map<String, String> rename, String col) {
        String n = rename.get(col);
        return n != null ? n : col;
    }

    private static String renderConstraint(TableConstraint t, Map<String, String> rename) {
        if (t.kind.equals("CHECK")) {
            String expr = t.check;
            for (Map.Entry<String, String> e : rename.entrySet()) expr = replaceIdentifier(expr, e.getKey(), e.getValue());
            return "CHECK (" + expr + ")";
        }
        List<String> cols = new ArrayList<>();
        for (String c : t.cols) cols.add(mapped(rename, c));
        if (t.kind.equals("UNIQUE")) return "UNIQUE (" + quotedList(cols) + ")";
        StringBuilder sb = new StringBuilder("FOREIGN KEY (").append(quotedList(cols)).append(") REFERENCES ").append(q(t.refTable));
        if (!t.refCols.isEmpty()) sb.append(" (").append(quotedList(t.refCols)).append(')');
        if (t.onUpdate != null && !t.onUpdate.isEmpty() && !t.onUpdate.equalsIgnoreCase("NO ACTION")) sb.append(" ON UPDATE ").append(t.onUpdate);
        if (t.onDelete != null && !t.onDelete.isEmpty() && !t.onDelete.equalsIgnoreCase("NO ACTION")) sb.append(" ON DELETE ").append(t.onDelete);
        return sb.toString();
    }

    private static boolean mentions(TableConstraint t, String column) {
        if (t.kind.equals("CHECK")) {
            return Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(column) + "(?![A-Za-z0-9_])").matcher(t.check).find();
        }
        return t.cols.contains(column);
    }

    /**
     * Rebuilds a table with new column definitions (type, PRIMARY KEY, NOT NULL, UNIQUE, DEFAULT, CHECK,
     * FOREIGN KEY, name, order, dropped or added columns) and copies the rows over.
     * ColDef.oldName links a definition to an existing column; null means a new column.
     * Table level constraints and the table options (WITHOUT ROWID ...) are kept unless named in removeConstraints.
     * Indexes and triggers are recreated where possible. Everything runs in one transaction: on any error
     * (for example existing NULLs in a column that became NOT NULL) the table is left exactly as it was.
     */
    public void alterTable(String table, List<ColDef> specs, Set<String> removeConstraints) {
        final Meta m = meta(table);
        if (m.isView()) throw new IllegalArgumentException("Views cannot be altered");
        if (SqlUtil.containsWord(m.sql, "GENERATED")) {
            throw new IllegalArgumentException("Tables with generated columns cannot be altered here. Use the SQL tab.");
        }
        if (specs.isEmpty()) throw new IllegalArgumentException("A table needs at least one column");

        Map<String, String> rename = new HashMap<>();
        Set<String> keptOld = new HashSet<>();
        for (ColDef d : specs) {
            if (d.oldName == null) continue;
            if (m.col(d.oldName) == null) throw new IllegalArgumentException("No such column: " + d.oldName);
            keptOld.add(d.oldName);
            if (d.name != null && !d.oldName.equals(d.name.trim())) rename.put(d.oldName, d.name.trim());
        }
        List<String> dropped = new ArrayList<>();
        for (Col c : m.cols) if (!keptOld.contains(c.name)) dropped.add(c.name);

        List<String> extras = new ArrayList<>();
        for (TableConstraint tc : tableConstraints(table)) {
            if (removeConstraints != null && removeConstraints.contains(tc.text)) continue;
            for (String gone : dropped) {
                if (mentions(tc, gone)) {
                    throw new IllegalArgumentException("Column \"" + gone + "\" is used by " + tc.text + ". Remove that constraint first.");
                }
            }
            extras.add(renderConstraint(tc, rename));
        }

        String tmp = "__np_alter_" + System.currentTimeMillis();
        String create = buildCreateTable(tmp, specs, extras, SqlUtil.tableTail(m.sql)); // validates before touching anything

        List<String> aux = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT sql FROM sqlite_master WHERE tbl_name = ? AND type IN ('index','trigger') AND sql IS NOT NULL",
                new String[]{table});
        try {
            while (c.moveToNext()) aux.add(c.getString(0));
        } finally {
            c.close();
        }

        List<String> newNames = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        for (ColDef d : specs) {
            if (d.oldName == null) continue; // new column: takes its default
            Col old = m.col(d.oldName);
            String expr = q(d.oldName);
            boolean hasDefault = d.dflt != null && !d.dflt.trim().isEmpty();
            if (d.notNull && !old.notNull && hasDefault) expr = "COALESCE(" + expr + ", " + defaultExpr(d.dflt) + ")";
            newNames.add(q(d.name.trim()));
            sources.add(expr);
        }

        // With foreign keys enforced, DROP TABLE would delete/cascade rows of child tables.
        boolean fkWasOn = scalarLong("PRAGMA foreign_keys") == 1;
        if (fkWasOn) db.execSQL("PRAGMA foreign_keys = OFF");
        db.beginTransaction();
        boolean legacy = false;
        try {
            try {
                // Without this SQLite >= 3.26 refuses the final RENAME while a view still refers to the table.
                db.execSQL("PRAGMA legacy_alter_table = ON");
                legacy = true;
            } catch (RuntimeException ignored) {
                // very old SQLite: no such pragma and no such check either
            }
            db.execSQL(create);
            if (!newNames.isEmpty()) {
                db.execSQL("INSERT INTO " + q(tmp) + " (" + join(newNames) + ") SELECT " + join(sources) + " FROM " + q(table));
            }
            db.execSQL("DROP TABLE " + q(table));
            db.execSQL("ALTER TABLE " + q(tmp) + " RENAME TO " + q(table));
            for (String sql : aux) {
                String fixed = sql;
                for (Map.Entry<String, String> e : rename.entrySet()) fixed = replaceIdentifier(fixed, e.getKey(), e.getValue());
                try {
                    db.execSQL(fixed);
                } catch (RuntimeException ignored) {
                    // index/trigger that depended on a dropped column cannot be recreated
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            if (legacy) {
                try {
                    db.execSQL("PRAGMA legacy_alter_table = OFF");
                } catch (RuntimeException ignored) {
                }
            }
            if (fkWasOn) {
                try {
                    db.execSQL("PRAGMA foreign_keys = ON");
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    /** Fallback for SQLite versions without ALTER TABLE RENAME/DROP COLUMN (also used by the tests). */
    void rebuild(String table, String column, String newName) {
        List<ColDef> specs = describeColumns(table);
        for (int i = 0; i < specs.size(); i++) {
            if (!column.equals(specs.get(i).oldName)) continue;
            if (newName == null) specs.remove(i);
            else specs.get(i).name = newName;
            break;
        }
        alterTable(table, specs, new HashSet<String>());
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static String replaceIdentifier(String sql, String from, String to) {
        Pattern p = Pattern.compile("[\"`\\[]?\\b" + Pattern.quote(from) + "\\b[\"`\\]]?", Pattern.CASE_INSENSITIVE);
        return p.matcher(sql).replaceAll(Matcher.quoteReplacement(q(to)));
    }

    // ------------------------------------------------------------------ indexes

    public void createIndex(String table, String name, List<String> cols, boolean unique) {
        checkName(name, "Index");
        if (cols.isEmpty()) throw new IllegalArgumentException("Choose at least one column");
        StringBuilder sb = new StringBuilder("CREATE ");
        if (unique) sb.append("UNIQUE ");
        sb.append("INDEX ").append(q(name.trim())).append(" ON ").append(q(table)).append(" (");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(q(cols.get(i).trim()));
        }
        sb.append(')');
        db.execSQL(sb.toString());
    }

    public void dropIndex(String name) {
        db.execSQL("DROP INDEX " + q(name));
    }
}
