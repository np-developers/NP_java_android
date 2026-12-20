package com.example.npjava;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** Pure JVM tests: run with `./gradlew testDebugUnitTest`. */
public class SqlUtilTest {

    @Test
    public void splitsSimpleStatements() {
        assertEquals(Arrays.asList("SELECT 1", "SELECT 2"), SqlUtil.split("SELECT 1; SELECT 2;"));
        assertEquals(Collections.singletonList("SELECT 1"), SqlUtil.split("SELECT 1"));
    }

    @Test
    public void semicolonsInsideQuotesAreNotSeparators() {
        assertEquals(Arrays.asList("INSERT INTO t VALUES('a;b')", "SELECT 2"),
                SqlUtil.split("INSERT INTO t VALUES('a;b'); SELECT 2"));
        assertEquals(Arrays.asList("INSERT INTO t VALUES('it''s;ok')", "SELECT 2"),
                SqlUtil.split("INSERT INTO t VALUES('it''s;ok'); SELECT 2"));
        assertEquals(Arrays.asList("SELECT \"a;b\" FROM t", "SELECT 2"), SqlUtil.split("SELECT \"a;b\" FROM t; SELECT 2"));
        assertEquals(Arrays.asList("SELECT [a;b] FROM t", "SELECT 2"), SqlUtil.split("SELECT [a;b] FROM t; SELECT 2"));
    }

    @Test
    public void commentsAreHandled() {
        assertEquals(Arrays.asList("SELECT /* ; */ 1", "SELECT 2"), SqlUtil.split("SELECT /* ; */ 1; SELECT 2"));
        assertEquals(Collections.singletonList("SELECT 1"), SqlUtil.split("-- nothing\n;\n /* x */ ; SELECT 1"));
        assertTrue(SqlUtil.split("  ;; ; ").isEmpty());
        assertTrue(SqlUtil.split("-- only a comment").isEmpty());
    }

    @Test
    public void triggerBodiesStayInOnePiece() {
        String trigger = "CREATE TRIGGER tr AFTER INSERT ON t BEGIN UPDATE t SET a=1; INSERT INTO log VALUES(1); END";
        assertEquals(Arrays.asList(trigger, "SELECT 3"), SqlUtil.split(trigger + "; SELECT 3"));
        String withCase = "CREATE TEMP TRIGGER tr AFTER INSERT ON t BEGIN UPDATE t SET a=CASE WHEN b>1 THEN 1 ELSE 2 END; DELETE FROM x; END";
        assertEquals(Arrays.asList(withCase, "SELECT 1"), SqlUtil.split(withCase + "; SELECT 1"));
    }

    @Test
    public void transactionKeywordsAreOrdinaryStatements() {
        assertEquals(Arrays.asList("BEGIN", "INSERT INTO t VALUES(1)", "COMMIT"),
                SqlUtil.split("BEGIN; INSERT INTO t VALUES(1); COMMIT;"));
    }

    @Test
    public void unterminatedStringDoesNotHang() {
        assertEquals(1, SqlUtil.split("SELECT 'abc; SELECT 2").size());
        assertEquals(1, SqlUtil.split("SELECT /* never closed; SELECT 2").size());
    }

    @Test
    public void classifiesStatements() {
        assertEquals("SELECT", SqlUtil.firstKeyword("  select * from t"));
        assertEquals("INSERT", SqlUtil.firstKeyword("-- c\n/* d */ insert into t values(1)"));
        assertEquals("SELECT", SqlUtil.firstKeyword("(SELECT 1)"));
        assertTrue(SqlUtil.returnsRows("SELECT 1"));
        assertTrue(SqlUtil.returnsRows("WITH a AS (SELECT 1) SELECT * FROM a"));
        assertTrue(SqlUtil.returnsRows("PRAGMA table_info(t)"));
        assertTrue(SqlUtil.returnsRows("EXPLAIN SELECT 1"));
        assertFalse(SqlUtil.returnsRows("INSERT INTO t VALUES(1)"));
        assertTrue(SqlUtil.returnsRows("INSERT INTO t VALUES(1) RETURNING id"));
        assertFalse(SqlUtil.returnsRows("INSERT INTO t VALUES('returning')"));
        assertFalse(SqlUtil.returnsRows("CREATE TABLE t(a)"));
        assertTrue(SqlUtil.isDml("update t set a=1"));
        assertFalse(SqlUtil.isDml("create table t(a)"));
    }

    @Test
    public void quoting() {
        assertEquals("\"a\"\"b\"", SqlUtil.quoteId("a\"b"));
        assertEquals("'it''s'", SqlUtil.quoteLit("it's"));
    }

    @Test
    public void affinityFollowsSqliteRules() {
        assertEquals("INTEGER", SqlUtil.affinity("BIGINT"));
        assertEquals("INTEGER", SqlUtil.affinity("int"));
        assertEquals("TEXT", SqlUtil.affinity("VARCHAR(255)"));
        assertEquals("TEXT", SqlUtil.affinity("CLOB"));
        assertEquals("BLOB", SqlUtil.affinity(""));
        assertEquals("BLOB", SqlUtil.affinity(null));
        assertEquals("REAL", SqlUtil.affinity("DOUBLE PRECISION"));
        assertEquals("REAL", SqlUtil.affinity("FLOAT"));
        assertEquals("NUMERIC", SqlUtil.affinity("BOOLEAN"));
        assertEquals("NUMERIC", SqlUtil.affinity("DECIMAL(10,2)"));
        assertEquals("NUMERIC", SqlUtil.affinity("DATETIME"));
    }

    @Test
    public void coerceConvertsOnlyWhenSafe() {
        assertEquals(42L, SqlUtil.coerce("42", "INTEGER"));
        assertEquals("4x", SqlUtil.coerce("4x", "INTEGER"));
        assertEquals(2.5, SqlUtil.coerce("2.5", "REAL"));
        assertEquals(7L, SqlUtil.coerce("7", "NUMERIC"));
        assertEquals(7.5, SqlUtil.coerce("7.5", "DECIMAL(10,2)"));
        assertEquals(" hi ", SqlUtil.coerce(" hi ", "TEXT"));
        assertEquals("007", SqlUtil.coerce("007", "VARCHAR(5)")); // text columns keep what was typed
    }

    @Test
    public void buildCreateTableProducesValidSql() {
        DbEngine.ColDef id = col("id", "INTEGER", true, true, false, false, "");
        DbEngine.ColDef name = col("name", "TEXT", false, false, true, false, "");
        DbEngine.ColDef city = col("city", "TEXT", false, false, false, false, "Surat");
        assertEquals("CREATE TABLE \"student\" (\n  \"id\" INTEGER PRIMARY KEY AUTOINCREMENT,\n  \"name\" TEXT NOT NULL,\n  \"city\" TEXT DEFAULT 'Surat'\n)",
                DbEngine.buildCreateTable("student", Arrays.asList(id, name, city)));
    }

    @Test
    public void buildCreateTableRejectsBadInput() {
        assertEquals("Add at least one column", failure("t", Collections.<DbEngine.ColDef>emptyList()));
        assertEquals("A column has no name", failure("t", Collections.singletonList(col(" ", "TEXT", false, false, false, false, ""))));
        assertEquals("Duplicate column name: A", failure("t", Arrays.asList(
                col("a", "TEXT", false, false, false, false, ""), col("A", "TEXT", false, false, false, false, ""))));
        assertEquals("AUTOINCREMENT needs an INTEGER PRIMARY KEY column (a)",
                failure("t", Collections.singletonList(col("a", "TEXT", true, true, false, false, ""))));
        assertEquals("Table name is empty", failure("  ", Collections.singletonList(col("a", "TEXT", false, false, false, false, ""))));
        assertEquals("Table names starting with \"sqlite_\" are reserved",
                failure("sqlite_x", Collections.singletonList(col("a", "TEXT", false, false, false, false, ""))));
    }


    @Test
    public void extractsCheckConstraintsIgnoringQuotesAndNesting() {
        assertEquals(Arrays.asList("x > (1+2)", "y <> ')'", "x < 'CHECK (9)'"),
                SqlUtil.extractChecks("CREATE TABLE \"a(b\" (x INT CHECK (x > (1+2)), y TEXT CHECK(y <> ')'), z, CHECK (x < 'CHECK (9)'))"));
        assertTrue(SqlUtil.extractChecks("CREATE TABLE t (a INT)").isEmpty());
        assertTrue(SqlUtil.extractChecks(null).isEmpty());
    }

    @Test
    public void tableTailKeepsTableOptions() {
        assertEquals("WITHOUT ROWID", SqlUtil.tableTail("CREATE TABLE t (a, b) WITHOUT ROWID"));
        assertEquals("", SqlUtil.tableTail("CREATE TABLE \"x)\" (a INT)"));
        assertEquals("STRICT", SqlUtil.tableTail("CREATE TABLE t (a INT CHECK (a > (0))) STRICT"));
    }

    @Test
    public void containsWordIgnoresQuotedText() {
        assertTrue(SqlUtil.containsWord("CREATE TABLE t (a INT GENERATED ALWAYS AS (1))", "GENERATED"));
        assertFalse(SqlUtil.containsWord("SELECT 'generated'", "GENERATED"));
        assertFalse(SqlUtil.containsWord("SELECT generated_at FROM t", "GENERATED"));
    }

    @Test
    public void buildCreateTableWithConstraintsAndTail() {
        DbEngine.ColDef id = col("id", "INTEGER", true, true, false, false, "");
        DbEngine.ColDef name = col("name", "VARCHAR(50)", false, false, true, true, "");
        DbEngine.ColDef age = col("age", "INTEGER", false, false, false, false, "18");
        age.check = "age >= 0";
        DbEngine.ColDef pid = col("pid", "INTEGER", false, false, false, false, "");
        pid.fkTable = "parent";
        pid.fkColumn = "id";
        pid.fkOnDelete = "cascade";
        DbEngine.ColDef pid2 = col("pid2", "INTEGER", false, false, false, false, "");
        pid2.fkTable = "parent";
        pid2.fkOnDelete = "NO ACTION";
        assertEquals("CREATE TABLE \"t\" (\n  \"id\" INTEGER PRIMARY KEY AUTOINCREMENT,\n  \"name\" VARCHAR(50) NOT NULL UNIQUE,\n"
                        + "  \"age\" INTEGER DEFAULT 18 CHECK (age >= 0),\n  \"pid\" INTEGER REFERENCES \"parent\" (\"id\") ON DELETE CASCADE,\n"
                        + "  \"pid2\" INTEGER REFERENCES \"parent\",\n  UNIQUE (\"name\", \"age\"),\n  CHECK (name <> '')\n)",
                DbEngine.buildCreateTable("t", Arrays.asList(id, name, age, pid, pid2),
                        Arrays.asList("UNIQUE (\"name\", \"age\")", "CHECK (name <> '')"), ""));

        DbEngine.ColDef k = col("k", "TEXT", true, false, false, false, "");
        k.pkOrder = 2;
        DbEngine.ColDef j = col("j", "TEXT", true, false, false, false, "");
        j.pkOrder = 1;
        assertEquals("CREATE TABLE \"w\" (\n  \"k\" TEXT,\n  \"j\" TEXT,\n  PRIMARY KEY (\"j\", \"k\")\n) WITHOUT ROWID",
                DbEngine.buildCreateTable("w", Arrays.asList(k, j), new java.util.ArrayList<String>(), "WITHOUT ROWID"));
    }


    @Test
    public void readsColumnCollationsOnly() {
        java.util.Map<String, String> m = SqlUtil.columnCollations(
                "CREATE TABLE t (\"Name\" TEXT COLLATE NOCASE NOT NULL, b TEXT, c TEXT COLLATE \"my coll\", "
                        + "CONSTRAINT x CHECK (b <> 'collate nocase'), d TEXT DEFAULT 'COLLATE RTRIM', UNIQUE (b))");
        assertEquals(2, m.size());
        assertEquals("NOCASE", m.get("name"));
        assertEquals("my coll", m.get("c"));
        assertTrue(SqlUtil.columnCollations("CREATE TABLE t (a INT)").isEmpty());
    }

    @Test
    public void defaultsAreWrittenAsValidLiterals() {
        String[][] cases = {{"1e5", "DEFAULT 1e5"}, {"\"abc\"", "DEFAULT 'abc'"}, {"x'AB'", "DEFAULT x'AB'"}, {"0x10", "DEFAULT 0x10"},
                {"-3", "DEFAULT -3"}, {"current_date", "DEFAULT CURRENT_DATE"}, {"plain", "DEFAULT 'plain'"}, {"'it''s'", "DEFAULT 'it''s'"},
                {"(1+2)", "DEFAULT (1+2)"}, {"null", "DEFAULT NULL"}};
        for (String[] c : cases) {
            DbEngine.ColDef d = col("v", "TEXT", false, false, false, false, c[0]);
            String sql = DbEngine.buildCreateTable("t", Collections.singletonList(d));
            assertTrue(c[0] + " -> " + sql, sql.contains(c[1]));
        }
    }

    @Test
    public void collationAndForeignKeyUpdateRuleAreWrittenBack() {
        DbEngine.ColDef name = col("name", "TEXT", false, false, true, false, "");
        name.collate = "NOCASE";
        DbEngine.ColDef pid = col("pid", "INTEGER", false, false, false, false, "");
        pid.fkTable = "parent";
        pid.fkOnDelete = "CASCADE";
        pid.fkOnUpdate = "SET NULL";
        assertEquals("CREATE TABLE \"t\" (\n  \"name\" TEXT COLLATE NOCASE NOT NULL,\n"
                        + "  \"pid\" INTEGER REFERENCES \"parent\" ON DELETE CASCADE ON UPDATE SET NULL\n)",
                DbEngine.buildCreateTable("t", Arrays.asList(name, pid)));
    }

    private static DbEngine.ColDef col(String n, String t, boolean pk, boolean ai, boolean nn, boolean uq, String d) {
        DbEngine.ColDef c = new DbEngine.ColDef();
        c.name = n; c.type = t; c.pk = pk; c.autoInc = ai; c.notNull = nn; c.unique = uq; c.dflt = d;
        return c;
    }

    private static String failure(String table, java.util.List<DbEngine.ColDef> cols) {
        try {
            DbEngine.buildCreateTable(table, cols);
            return "no error";
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }
}
