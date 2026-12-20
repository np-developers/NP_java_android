package com.example.npjava.jdbc;

import com.example.npjava.DbEngine;
import com.example.npjava.SqlUtil;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/** The commonly used part of DatabaseMetaData (tables, columns, keys, indexes, product info). */
public class JDatabaseMetaData {

    static final String DRIVER_NAME = "NP Java SQLite JDBC";
    static final String DRIVER_VERSION = "1.0";

    private final JConnection conn;
    private String sqliteVersion;

    JDatabaseMetaData(JConnection conn) {
        this.conn = conn;
    }

    private ResultSet result(String[] names, List<Object[]> data) {
        return JdbcProxy.wrap(ResultSet.class, new JResultSet(new Rows.OfList(names, data), 0));
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int num(Object o) {
        return o instanceof Number ? ((Number) o).intValue() : 0;
    }

    private List<Object[]> pragma(String sql) throws SQLException {
        Rows r = conn.query(sql, null);
        try {
            List<Object[]> out = new ArrayList<>();
            for (int i = 0; i < r.size(); i++) {
                Object[] row = new Object[r.columnCount()];
                for (int c = 0; c < row.length; c++) row[c] = r.get(i, c);
                out.add(row);
            }
            return out;
        } finally {
            r.close();
        }
    }

    // ------------------------------------------------------------ product info

    public String getDatabaseProductName() { return "SQLite"; }

    public String getDatabaseProductVersion() throws SQLException {
        if (sqliteVersion == null) {
            List<Object[]> r = pragma("SELECT sqlite_version()");
            sqliteVersion = r.isEmpty() ? "3" : str(r.get(0)[0]);
        }
        return sqliteVersion;
    }

    public int getDatabaseMajorVersion() throws SQLException {
        return Integer.parseInt(getDatabaseProductVersion().split("\\.")[0]);
    }

    public int getDatabaseMinorVersion() throws SQLException {
        String[] p = getDatabaseProductVersion().split("\\.");
        return p.length > 1 ? Integer.parseInt(p[1]) : 0;
    }

    public String getDriverName() { return DRIVER_NAME; }
    public String getDriverVersion() { return DRIVER_VERSION; }
    public int getDriverMajorVersion() { return 1; }
    public int getDriverMinorVersion() { return 0; }
    public int getJDBCMajorVersion() { return 4; }
    public int getJDBCMinorVersion() { return 2; }
    public String getURL() { return conn.url; }
    public String getUserName() { return ""; }
    public boolean isReadOnly() { return false; }
    public Connection getConnection() { return conn.self(); }

    // ------------------------------------------------------------ capabilities

    public boolean allProceduresAreCallable() { return false; }
    public boolean allTablesAreSelectable() { return true; }
    public boolean usesLocalFiles() { return true; }
    public boolean usesLocalFilePerTable() { return false; }
    public boolean supportsTransactions() { return true; }
    public boolean supportsBatchUpdates() { return true; }
    public boolean supportsGetGeneratedKeys() { return true; }
    public boolean supportsSavepoints() { return true; }
    public boolean supportsMultipleResultSets() { return false; }
    public boolean supportsMixedCaseIdentifiers() { return true; }
    public boolean supportsAlterTableWithAddColumn() { return true; }
    public boolean supportsAlterTableWithDropColumn() { return false; }
    public boolean supportsResultSetType(int type) { return true; }
    public boolean supportsResultSetConcurrency(int type, int concurrency) { return concurrency == ResultSet.CONCUR_READ_ONLY; }
    public boolean supportsTransactionIsolationLevel(int level) { return level == Connection.TRANSACTION_SERIALIZABLE; }
    public int getDefaultTransactionIsolation() { return Connection.TRANSACTION_SERIALIZABLE; }
    public boolean nullsAreSortedHigh() { return false; }
    public boolean nullsAreSortedLow() { return true; }
    public String getIdentifierQuoteString() { return "\""; }
    public String getSearchStringEscape() { return "\\"; }
    public String getExtraNameCharacters() { return ""; }
    public String getSQLKeywords() { return ""; }
    public String getSchemaTerm() { return "schema"; }
    public String getCatalogTerm() { return "catalog"; }
    public String getProcedureTerm() { return "procedure"; }
    public String getCatalogSeparator() { return "."; }
    public int getMaxConnections() { return 0; }

    // ------------------------------------------------------------ catalog queries

    public ResultSet getTableTypes() {
        List<Object[]> data = new ArrayList<>();
        data.add(new Object[]{"SYSTEM TABLE"});
        data.add(new Object[]{"TABLE"});
        data.add(new Object[]{"VIEW"});
        return result(new String[]{"TABLE_TYPE"}, data);
    }

    public ResultSet getCatalogs() {
        return result(new String[]{"TABLE_CAT"}, new ArrayList<>());
    }

    public ResultSet getSchemas() {
        return result(new String[]{"TABLE_SCHEM", "TABLE_CATALOG"}, new ArrayList<>());
    }

    public ResultSet getSchemas(String catalog, String schemaPattern) {
        return getSchemas();
    }

    public ResultSet getTables(String catalog, String schemaPattern, String tableNamePattern, String[] types) throws SQLException {
        String pattern = tableNamePattern == null ? "%" : tableNamePattern;
        Rows r = conn.query("SELECT name, type FROM sqlite_master WHERE type IN ('table','view') AND name LIKE ? ORDER BY type, name",
                new Object[]{pattern});
        List<Object[]> data = new ArrayList<>();
        try {
            for (int i = 0; i < r.size(); i++) {
                String name = str(r.get(i, 0));
                String type = "view".equals(str(r.get(i, 1))) ? "VIEW" : (DbEngine.isInternalTable(name) ? "SYSTEM TABLE" : "TABLE");
                if (types != null) {
                    boolean wanted = false;
                    for (String t : types) {
                        if (t != null && t.equalsIgnoreCase(type)) wanted = true;
                    }
                    if (!wanted) continue;
                }
                data.add(new Object[]{null, null, name, type, null, null, null, null, null, null});
            }
        } finally {
            r.close();
        }
        return result(new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS", "TYPE_CAT",
                "TYPE_SCHEM", "TYPE_NAME", "SELF_REFERENCING_COL_NAME", "REF_GENERATION"}, data);
    }

    static int sqlType(String declared) {
        String t = declared == null ? "" : declared.toUpperCase();
        if (t.contains("BIGINT")) return Types.BIGINT;
        if (t.contains("SMALLINT")) return Types.SMALLINT;
        if (t.contains("TINYINT")) return Types.TINYINT;
        if (t.contains("BOOL")) return Types.BOOLEAN;
        if (t.contains("INT")) return Types.INTEGER;
        if (t.contains("TIMESTAMP") || t.contains("DATETIME")) return Types.TIMESTAMP;
        if (t.equals("DATE")) return Types.DATE;
        if (t.equals("TIME")) return Types.TIME;
        if (t.contains("BLOB")) return Types.BLOB;
        if (t.contains("DECIMAL")) return Types.DECIMAL;
        if (t.contains("NUMERIC")) return Types.NUMERIC;
        if (t.contains("REAL")) return Types.REAL;
        if (t.contains("FLOA")) return Types.FLOAT;
        if (t.contains("DOUB")) return Types.DOUBLE;
        if (t.startsWith("CHAR")) return Types.CHAR;
        return Types.VARCHAR;
    }

    private List<String> tableNames(String tablePattern) throws SQLException {
        List<String> names = new ArrayList<>();
        Rows r = conn.query("SELECT name FROM sqlite_master WHERE type IN ('table','view') AND name LIKE ? ORDER BY name",
                new Object[]{tablePattern == null ? "%" : tablePattern});
        try {
            for (int i = 0; i < r.size(); i++) names.add(str(r.get(i, 0)));
        } finally {
            r.close();
        }
        return names;
    }

    public ResultSet getColumns(String catalog, String schemaPattern, String tableNamePattern, String columnNamePattern) throws SQLException {
        String colLike = columnNamePattern == null ? "%" : columnNamePattern.toLowerCase();
        List<Object[]> data = new ArrayList<>();
        for (String table : tableNames(tableNamePattern)) {
            for (Object[] c : pragma("PRAGMA table_info(" + SqlUtil.quoteId(table) + ")")) {
                String name = str(c[1]);
                if (!likeMatch(name.toLowerCase(), colLike)) continue;
                String type = str(c[2]);
                boolean notNull = num(c[3]) != 0;
                data.add(new Object[]{null, null, table, name, sqlType(type), type == null ? "" : type, 2000000000, null, 0, 10,
                        notNull ? DatabaseMetaData.columnNoNulls : DatabaseMetaData.columnNullable, null, str(c[4]), null, null,
                        2000000000, num(c[0]) + 1, notNull ? "NO" : "YES", null, null, null, null,
                        (num(c[5]) > 0 && "INTEGER".equalsIgnoreCase(type)) ? "YES" : "NO", "NO"});
            }
        }
        return result(new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME",
                "COLUMN_SIZE", "BUFFER_LENGTH", "DECIMAL_DIGITS", "NUM_PREC_RADIX", "NULLABLE", "REMARKS", "COLUMN_DEF",
                "SQL_DATA_TYPE", "SQL_DATETIME_SUB", "CHAR_OCTET_LENGTH", "ORDINAL_POSITION", "IS_NULLABLE",
                "SCOPE_CATALOG", "SCOPE_SCHEMA", "SCOPE_TABLE", "SOURCE_DATA_TYPE", "IS_AUTOINCREMENT",
                "IS_GENERATEDCOLUMN"}, data);
    }

    /** Minimal SQL LIKE matcher supporting % and _ (used for column name patterns). */
    private static boolean likeMatch(String text, String pattern) {
        StringBuilder rx = new StringBuilder();
        for (char ch : pattern.toCharArray()) {
            if (ch == '%') rx.append(".*");
            else if (ch == '_') rx.append('.');
            else rx.append(java.util.regex.Pattern.quote(String.valueOf(ch)));
        }
        return text.matches(rx.toString());
    }

    public ResultSet getPrimaryKeys(String catalog, String schema, String table) throws SQLException {
        List<Object[]> data = new ArrayList<>();
        for (Object[] c : pragma("PRAGMA table_info(" + SqlUtil.quoteId(table) + ")")) {
            int pk = num(c[5]);
            if (pk > 0) data.add(new Object[]{null, null, table, str(c[1]), (short) pk, null});
        }
        data.sort((a, b) -> Short.compare((Short) a[4], (Short) b[4]));
        return result(new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME"}, data);
    }

    public ResultSet getIndexInfo(String catalog, String schema, String table, boolean unique, boolean approximate) throws SQLException {
        List<Object[]> data = new ArrayList<>();
        for (Object[] idx : pragma("PRAGMA index_list(" + SqlUtil.quoteId(table) + ")")) {
            String name = str(idx[1]);
            boolean isUnique = num(idx[2]) != 0;
            if (unique && !isUnique) continue;
            for (Object[] col : pragma("PRAGMA index_info(" + SqlUtil.quoteId(name) + ")")) {
                data.add(new Object[]{null, null, table, !isUnique, null, name, (short) DatabaseMetaData.tableIndexOther,
                        (short) (num(col[0]) + 1), str(col[2]), "A", 0, 0, null});
            }
        }
        return result(new String[]{"TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "NON_UNIQUE", "INDEX_QUALIFIER", "INDEX_NAME",
                "TYPE", "ORDINAL_POSITION", "COLUMN_NAME", "ASC_OR_DESC", "CARDINALITY", "PAGES", "FILTER_CONDITION"}, data);
    }

    private static final String[] FK_COLUMNS = {"PKTABLE_CAT", "PKTABLE_SCHEM", "PKTABLE_NAME", "PKCOLUMN_NAME",
            "FKTABLE_CAT", "FKTABLE_SCHEM", "FKTABLE_NAME", "FKCOLUMN_NAME", "KEY_SEQ", "UPDATE_RULE", "DELETE_RULE",
            "FK_NAME", "PK_NAME", "DEFERRABILITY"};

    private static short rule(String r) {
        if (r == null) return DatabaseMetaData.importedKeyNoAction;
        switch (r.toUpperCase()) {
            case "CASCADE": return DatabaseMetaData.importedKeyCascade;
            case "SET NULL": return DatabaseMetaData.importedKeySetNull;
            case "SET DEFAULT": return DatabaseMetaData.importedKeySetDefault;
            case "RESTRICT": return DatabaseMetaData.importedKeyRestrict;
            default: return DatabaseMetaData.importedKeyNoAction;
        }
    }

    public ResultSet getImportedKeys(String catalog, String schema, String table) throws SQLException {
        List<Object[]> data = new ArrayList<>();
        for (Object[] fk : pragma("PRAGMA foreign_key_list(" + SqlUtil.quoteId(table) + ")")) {
            data.add(new Object[]{null, null, str(fk[2]), str(fk[4]), null, null, table, str(fk[3]),
                    (short) (num(fk[1]) + 1), rule(str(fk[5])), rule(str(fk[6])), null, null,
                    (short) DatabaseMetaData.importedKeyNotDeferrable});
        }
        return result(FK_COLUMNS, data);
    }

    public ResultSet getExportedKeys(String catalog, String schema, String table) {
        return result(FK_COLUMNS, new ArrayList<>());
    }
}
