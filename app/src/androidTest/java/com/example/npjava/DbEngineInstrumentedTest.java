package com.example.npjava;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.database.sqlite.SQLiteConstraintException;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Runs on a device/emulator against the real SQLite engine:
 *   ./gradlew connectedDebugAndroidTest
 * or right click the class in Android Studio -> Run.
 */
@RunWith(AndroidJUnit4.class)
public class DbEngineInstrumentedTest {

    private File file;
    private DbEngine db;

    @Before
    public void setUp() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        file = new File(ctx.getCacheDir(), "engine_test_" + System.nanoTime() + ".db");
        db = new DbEngine(file);
    }

    @After
    public void tearDown() {
        db.close();
        SQLiteDatabase.deleteDatabase(file);
    }

    // ------------------------------------------------------------------ helpers

    private static DbEngine.ColDef col(String name, String type, boolean pk, boolean ai, boolean nn, boolean uq, String dflt) {
        DbEngine.ColDef c = new DbEngine.ColDef();
        c.name = name; c.type = type; c.pk = pk; c.autoInc = ai; c.notNull = nn; c.unique = uq; c.dflt = dflt;
        return c;
    }

    private void createStudent() {
        db.createTable("student", Arrays.asList(
                col("id", "INTEGER", true, true, false, false, ""),
                col("name", "TEXT", false, false, true, false, ""),
                col("age", "INTEGER", false, false, false, false, "18"),
                col("email", "TEXT", false, false, false, true, "")));
    }

    private List<DbEngine.Change> row(Object... kv) {
        List<DbEngine.Change> out = new ArrayList<>();
        for (int i = 0; i < kv.length; i += 2) out.add(new DbEngine.Change((String) kv[i], kv[i + 1]));
        return out;
    }

    private long count(String table) {
        return db.count(table, "");
    }

    private List<String> names(List<DbEngine.ObjInfo> list) {
        List<String> out = new ArrayList<>();
        for (DbEngine.ObjInfo o : list) out.add(o.name);
        return out;
    }

    private List<String> colNames(DbEngine.Meta m) {
        List<String> out = new ArrayList<>();
        for (DbEngine.Col c : m.cols) out.add(c.name);
        return out;
    }

    // ------------------------------------------------------------------ tables

    @Test
    public void createTableAndListObjects() {
        createStudent();
        db.run("CREATE VIEW v_adults AS SELECT name FROM student WHERE age >= 18", 10);
        List<DbEngine.ObjInfo> objs = db.listObjects();
        assertEquals(Arrays.asList("student", "v_adults"), names(objs));
        assertFalse(objs.get(0).isView());
        assertTrue(objs.get(1).isView());
        assertEquals(4, objs.get(0).cols);
        assertEquals(0, objs.get(0).rows);
        assertFalse("sqlite_sequence must stay hidden", names(objs).contains("sqlite_sequence"));
    }

    @Test
    public void metaDescribesColumns() {
        createStudent();
        DbEngine.Meta m = db.meta("student");
        assertEquals("table", m.type);
        assertTrue(m.hasRowid);
        assertEquals(Arrays.asList("id", "name", "age", "email"), colNames(m));
        assertEquals(Arrays.asList("id"), m.pkCols);
        assertTrue(m.col("name").notNull);
        assertEquals("18", m.col("age").dflt);
        assertTrue(m.sql.contains("AUTOINCREMENT"));
    }

    @Test
    public void specialTableAndColumnNames() {
        String table = "we\"ird na-me \u0A97\u0AC1\u0A9C";
        db.createTable(table, Arrays.asList(
                col("id", "INTEGER", true, false, false, false, ""),
                col("select", "TEXT", false, false, false, false, ""),
                col("col with \"quote\"", "TEXT", false, false, false, false, "")));
        DbEngine.Meta m = db.meta(table);
        db.insertRow(m, row("id", 1L, "select", "x", "col with \"quote\"", "y"));
        DbEngine.Page p = db.page(m, "", null, true, 10, 0);
        assertEquals(1, p.rows.size());
        assertEquals("y", p.rows.get(0)[2]);
        db.renameTable(table, "plain");
        db.dropObject("plain", false);
        assertEquals(0, db.listObjects().size());
    }

    @Test
    public void renameEmptyAndDropTable() {
        createStudent();
        db.insertRow(db.meta("student"), row("name", "A"));
        db.insertRow(db.meta("student"), row("name", "B"));
        db.renameTable("student", "pupil");
        assertEquals(Arrays.asList("pupil"), names(db.listObjects()));
        assertEquals(2, count("pupil"));
        db.emptyTable("pupil");
        assertEquals(0, count("pupil"));
        // AUTOINCREMENT counter is reset by emptyTable
        db.insertRow(db.meta("pupil"), row("name", "C"));
        DbEngine.Page p = db.page(db.meta("pupil"), "", null, true, 10, 0);
        assertEquals(1L, p.rowIds.get(0).longValue());
        db.dropObject("pupil", false);
        assertEquals(0, db.listObjects().size());
    }

    @Test
    public void invalidOperationsFailWithReadableErrors() {
        createStudent();
        try {
            db.renameTable("student", "student");
            fail("renaming a table to its own name must fail");
        } catch (RuntimeException expected) {
            assertNotNull(expected.getMessage());
        }
        try {
            db.createTable("student", Arrays.asList(col("a", "TEXT", false, false, false, false, "")));
            fail("duplicate table must fail");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toLowerCase().contains("already exists"));
        }
        try {
            db.meta("nope");
            fail("meta of a missing table must fail");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("nope"));
        }
        try {
            db.dropObject("nope", false);
            fail();
        } catch (RuntimeException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    // ------------------------------------------------------------------ rows

    @Test
    public void insertUpdateDeleteRows() {
        createStudent();
        DbEngine.Meta m = db.meta("student");
        long id1 = db.insertRow(m, row("name", "Asha", "age", 20L, "email", "a@x"));
        long id2 = db.insertRow(m, row("name", "Bob"));
        assertEquals(1L, id1);
        assertEquals(2L, id2);
        assertEquals(2, count("student"));

        DbEngine.Page p = db.page(m, "", null, true, 50, 0);
        assertEquals(Arrays.asList("id", "name", "age", "email"), p.cols);
        assertEquals("Bob", p.rows.get(1)[1]);
        assertEquals("default value applied", 18L, p.rows.get(1)[2]);
        assertNull("omitted nullable column is NULL", p.rows.get(1)[3]);

        assertEquals(1, db.updateRow(m, p, 1, row("age", 33L, "email", null)));
        p = db.page(m, "", null, true, 50, 0);
        assertEquals(33L, p.rows.get(1)[2]);
        assertNull(p.rows.get(1)[3]);

        assertEquals(1, db.deleteRow(m, p, 0));
        assertEquals(1, count("student"));
        assertEquals("Bob", db.page(m, "", null, true, 50, 0).rows.get(0)[1]);
    }

    @Test
    public void insertDefaultValuesAndConstraintErrors() {
        createStudent();
        DbEngine.Meta m = db.meta("student");
        try {
            db.insertRow(m, row());
            fail("name is NOT NULL, DEFAULT VALUES must fail");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("NOT NULL"));
        }
        db.insertRow(m, row("name", "A", "email", "dup@x"));
        try {
            db.insertRow(m, row("name", "B", "email", "dup@x"));
            fail("UNIQUE must fail");
        } catch (SQLiteConstraintException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("UNIQUE"));
        }
        try {
            db.insertRow(m, row("id", 1L, "name", "C"));
            fail("PRIMARY KEY must fail");
        } catch (SQLiteConstraintException expected) {
            assertNotNull(expected.getMessage());
        }
        assertEquals("failed inserts must not leave rows behind", 1, count("student"));
    }

    @Test
    public void pagingSortingAndFilter() {
        db.createTable("n", Arrays.asList(col("id", "INTEGER", true, false, false, false, ""), col("v", "TEXT", false, false, false, false, "")));
        DbEngine.Meta m = db.meta("n");
        db.run("BEGIN", 1);
        for (int i = 1; i <= 120; i++) db.insertRow(m, row("id", (long) i, "v", "v" + (i % 7)));
        db.run("COMMIT", 1);

        assertEquals(120, count("n"));
        DbEngine.Page p0 = db.page(m, "", null, true, 50, 0);
        DbEngine.Page p2 = db.page(m, "", null, true, 50, 100);
        assertEquals(50, p0.rows.size());
        assertEquals(20, p2.rows.size());
        assertEquals(101L, p2.rows.get(0)[0]);
        assertEquals("no rows beyond the end", 0, db.page(m, "", null, true, 50, 150).rows.size());

        DbEngine.Page desc = db.page(m, "", "id", false, 3, 0);
        assertEquals(Arrays.asList(120L, 119L, 118L), Arrays.asList((Long) desc.rows.get(0)[0], (Long) desc.rows.get(1)[0], (Long) desc.rows.get(2)[0]));

        assertEquals(17, db.count("n", "v = 'v3'"));
        assertEquals(17, db.page(m, "v = 'v3'", null, true, 50, 0).rows.size());
        assertEquals("unknown sort column is ignored, not injected", 50, db.page(m, "", "no_such_col", true, 50, 0).rows.size());
        try {
            db.count("n", "this is not sql");
            fail("bad filter must raise an error the UI can show");
        } catch (RuntimeException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void withoutRowidTablesAreEditedByPrimaryKey() {
        db.run("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT) WITHOUT ROWID", 1);
        DbEngine.Meta m = db.meta("kv");
        assertFalse(m.hasRowid);
        assertEquals(Arrays.asList("k"), m.pkCols);
        db.insertRow(m, row("k", "a", "v", "1"));
        db.insertRow(m, row("k", "b", "v", "2"));
        DbEngine.Page p = db.page(m, "", "k", true, 10, 0);
        assertEquals(2, p.rows.size());
        assertNull(p.rowIds.get(0));
        assertEquals(1, db.updateRow(m, p, 1, row("v", "changed")));
        assertEquals(1, db.deleteRow(m, p, 0));
        p = db.page(m, "", null, true, 10, 0);
        assertEquals(1, p.rows.size());
        assertEquals("changed", p.rows.get(0)[1]);
    }

    @Test
    public void compositePrimaryKeyWithoutRowid() {
        db.run("CREATE TABLE e (s INTEGER, c INTEGER, g TEXT, PRIMARY KEY (s, c)) WITHOUT ROWID", 1);
        DbEngine.Meta m = db.meta("e");
        db.insertRow(m, row("s", 1L, "c", 1L, "g", "A"));
        db.insertRow(m, row("s", 1L, "c", 2L, "g", "B"));
        db.insertRow(m, row("s", 2L, "c", 1L, "g", "C"));
        DbEngine.Page p = db.page(m, "", "g", true, 10, 0);
        assertEquals(1, db.updateRow(m, p, 1, row("g", "BB")));
        assertEquals("only the addressed row changes", 1, db.count("e", "g = 'BB'"));
        assertEquals(1, db.deleteRow(m, p, 2));
        assertEquals(2, count("e"));
    }

    @Test
    public void viewsAreReadOnly() {
        createStudent();
        db.run("CREATE VIEW v AS SELECT name FROM student", 1);
        DbEngine.Meta m = db.meta("v");
        assertTrue(m.isView());
        assertFalse(m.hasRowid);
        try {
            db.insertRow(m, row("name", "x"));
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("read-only"));
        }
    }

    @Test
    public void blobsAndNullsSurviveRoundTrip() {
        db.createTable("b", Arrays.asList(col("id", "INTEGER", true, false, false, false, ""), col("data", "BLOB", false, false, false, false, ""),
                col("note", "TEXT", false, false, false, false, "")));
        DbEngine.Meta m = db.meta("b");
        byte[] bytes = new byte[300];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) i;
        db.insertRow(m, row("id", 1L, "data", bytes, "note", null));
        DbEngine.Page p = db.page(m, "", null, true, 10, 0);
        assertTrue(p.rows.get(0)[1] instanceof byte[]);
        org.junit.Assert.assertArrayEquals(bytes, (byte[]) p.rows.get(0)[1]);
        assertNull(p.rows.get(0)[2]);
    }

    // ------------------------------------------------------------------ run()

    @Test
    public void runClassifiesStatements() {
        DbEngine.Result ddl = db.run("CREATE TABLE t (a INTEGER, b TEXT)", 500);
        assertFalse(ddl.isQuery);
        assertEquals(-1, ddl.affected);

        DbEngine.Result ins = db.run("INSERT INTO t VALUES (1,'x'),(2,'y'),(3,'z')", 500);
        assertFalse(ins.isQuery);
        assertEquals(3, ins.affected);

        DbEngine.Result upd = db.run("UPDATE t SET b = 'q' WHERE a > 1", 500);
        assertEquals(2, upd.affected);
        assertEquals(0, db.run("UPDATE t SET b = 'q' WHERE a > 100", 500).affected);

        DbEngine.Result sel = db.run("SELECT a, b FROM t ORDER BY a;", 500);
        assertTrue(sel.isQuery);
        assertEquals(Arrays.asList("a", "b"), sel.cols);
        assertEquals(3, sel.rows.size());
        assertFalse(sel.truncated);

        DbEngine.Result pragma = db.run("PRAGMA table_info(t)", 500);
        assertTrue(pragma.isQuery);
        assertEquals(2, pragma.rows.size());

        DbEngine.Result setter = db.run("PRAGMA user_version = 7", 500);
        assertFalse("setter PRAGMA returns no result set", setter.isQuery);
        assertEquals(7L, db.run("PRAGMA user_version", 5).rows.get(0)[0]);

        DbEngine.Result del = db.run("DELETE FROM t", 500);
        assertEquals(3, del.affected);
        assertEquals(0, db.run("SELECT * FROM t", 500).rows.size());

        DbEngine.Result expl = db.run("EXPLAIN QUERY PLAN SELECT * FROM t", 500);
        assertTrue(expl.isQuery);
        assertTrue(db.run("SELECT 1 AS one, 'two' AS two, 3.5 AS three, NULL AS four", 5).rows.get(0)[3] == null);
    }

    @Test
    public void runTruncatesLargeResults() {
        db.run("CREATE TABLE t (a INTEGER)", 1);
        db.run("BEGIN", 1);
        for (int i = 0; i < 1200; i++) db.run("INSERT INTO t VALUES (" + i + ")", 1);
        db.run("COMMIT", 1);
        DbEngine.Result r = db.run("SELECT * FROM t", 500);
        assertEquals(500, r.rows.size());
        assertTrue(r.truncated);
        assertFalse(db.run("SELECT * FROM t LIMIT 500", 500).truncated);
    }

    @Test
    public void runReportsSqlErrors() {
        String[] bad = {"SELEC 1", "SELECT * FROM missing", "INSERT INTO nope VALUES (1)", "CREATE TABLE (", "DROP TABLE missing"};
        for (String sql : bad) {
            try {
                db.run(sql, 10);
                fail("expected an error for: " + sql);
            } catch (RuntimeException expected) {
                assertNotNull(expected.getMessage());
            }
        }
        assertEquals("engine stays usable after errors", 1L, db.run("SELECT 1", 5).rows.get(0)[0]);
    }

    @Test
    public void sqlConsoleTransactionsWork() {
        db.run("CREATE TABLE t (a INTEGER)", 1);
        for (String s : SqlUtil.split("BEGIN; INSERT INTO t VALUES (1); INSERT INTO t VALUES (2); ROLLBACK;")) db.run(s, 10);
        assertEquals("ROLLBACK from the SQL tab undoes the inserts", 0, count("t"));
        for (String s : SqlUtil.split("BEGIN; INSERT INTO t VALUES (1); COMMIT;")) db.run(s, 10);
        assertEquals(1, count("t"));
        for (String s : SqlUtil.split("SAVEPOINT a; INSERT INTO t VALUES (2); ROLLBACK TO a; RELEASE a;")) db.run(s, 10);
        assertEquals(1, count("t"));
    }

    @Test
    public void triggersAndViewsViaScript() {
        String script = "CREATE TABLE t (a INTEGER); CREATE TABLE log (msg TEXT);"
                + "CREATE TRIGGER trg AFTER INSERT ON t BEGIN INSERT INTO log VALUES ('inserted ' || NEW.a); INSERT INTO log VALUES ('second'); END;"
                + "INSERT INTO t VALUES (5); CREATE VIEW lv AS SELECT * FROM log; SELECT * FROM lv;";
        List<String> parts = SqlUtil.split(script);
        assertEquals(6, parts.size());
        DbEngine.Result last = null;
        for (String s : parts) last = db.run(s, 100);
        assertEquals(2, last.rows.size());
        assertEquals("inserted 5", last.rows.get(0)[0]);
    }

    // ------------------------------------------------------------------ columns + indexes

    private void createKidSchema() {
        db.run("CREATE TABLE parent (id INTEGER PRIMARY KEY, name TEXT)", 1);
        db.run("CREATE TABLE kid (id INTEGER PRIMARY KEY AUTOINCREMENT, pid INTEGER, nick TEXT NOT NULL DEFAULT 'n', score REAL,"
                + " FOREIGN KEY (pid) REFERENCES parent(id) ON DELETE CASCADE)", 1);
        db.run("CREATE INDEX kid_nick ON kid (nick)", 1);
        db.run("CREATE INDEX kid_score ON kid (score)", 1);
        db.run("INSERT INTO parent VALUES (1, 'P')", 1);
        db.run("INSERT INTO kid (pid, nick, score) VALUES (1, 'a', 1.5), (1, 'b', 2.5), (1, 'c', NULL)", 1);
    }

    @Test
    public void addColumn() {
        createKidSchema();
        DbEngine.ColDef plain = col("phone", "TEXT", false, false, false, false, "");
        db.addColumn("kid", plain);
        db.addColumn("kid", col("grade", "TEXT", false, false, true, false, "A"));
        DbEngine.Meta m = db.meta("kid");
        assertEquals(Arrays.asList("id", "pid", "nick", "score", "phone", "grade"), colNames(m));
        assertEquals("existing rows get the default", "A", db.page(m, "", "id", true, 1, 0).rows.get(0)[5]);
        try {
            db.addColumn("kid", col("bad", "TEXT", false, false, true, false, ""));
            fail("NOT NULL without default must be refused");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("default"));
        }
    }

    @Test
    public void renameAndDropColumnUseWhateverTheDeviceSupports() {
        createKidSchema();
        boolean rebuilt1 = db.renameColumn("kid", "nick", "alias");
        DbEngine.Meta m = db.meta("kid");
        assertEquals(Arrays.asList("id", "pid", "alias", "score"), colNames(m));
        assertEquals(3, count("kid"));
        assertEquals("a", db.page(m, "", "id", true, 1, 0).rows.get(0)[2]);

        boolean rebuilt2 = db.dropColumn("kid", "score");
        m = db.meta("kid");
        assertEquals(Arrays.asList("id", "pid", "alias"), colNames(m));
        assertEquals(3, count("kid"));
        System.out.println("renameColumn rebuilt=" + rebuilt1 + ", dropColumn rebuilt=" + rebuilt2 + ", sqlite=" + db.sqliteVersion());
    }

    @Test
    public void dropColumnRefusesDangerousRequests() {
        createKidSchema();
        try {
            db.dropColumn("kid", "id");
            fail("dropping the primary key must be refused");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().toLowerCase().contains("primary key"));
        }
        db.run("CREATE TABLE one (a INTEGER)", 1);
        try {
            db.dropColumn("one", "a");
            fail("dropping the only column must be refused");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().toLowerCase().contains("only column"));
        }
        assertEquals(3, count("kid"));
    }

    /** The fallback used on SQLite < 3.25/3.35 is forced here so it is tested on every device. */
    @Test
    public void rebuildFallbackKeepsDataKeysIndexesAndForeignKeys() {
        createKidSchema();
        db.run("CREATE VIEW kid_view AS SELECT id, nick FROM kid", 1);

        db.rebuild("kid", "nick", "alias");
        DbEngine.Meta m = db.meta("kid");
        assertEquals(Arrays.asList("id", "pid", "alias", "score"), colNames(m));
        assertEquals("rows kept", 3, count("kid"));
        assertEquals(Arrays.asList("a", "b", "c"), Arrays.asList(
                (String) db.page(m, "", "id", true, 5, 0).rows.get(0)[2],
                (String) db.page(m, "", "id", true, 5, 0).rows.get(1)[2],
                (String) db.page(m, "", "id", true, 5, 0).rows.get(2)[2]));
        assertEquals(Arrays.asList("id"), m.pkCols);
        assertTrue("AUTOINCREMENT kept", m.sql.toUpperCase().contains("AUTOINCREMENT"));
        assertTrue("NOT NULL kept", m.col("alias").notNull);
        assertEquals("DEFAULT kept", "'n'", m.col("alias").dflt);
        assertEquals("foreign key kept", 1, db.foreignKeys("kid").size());
        assertEquals("parent", db.foreignKeys("kid").get(0).table);
        assertEquals("pid", db.foreignKeys("kid").get(0).from);
        assertEquals("CASCADE", db.foreignKeys("kid").get(0).onDelete);

        boolean aliasIndex = false, scoreIndex = false;
        for (DbEngine.IndexInfo ix : db.indexes("kid")) {
            if (ix.name.equals("kid_nick") && ix.cols.equals(Arrays.asList("alias"))) aliasIndex = true;
            if (ix.name.equals("kid_score")) scoreIndex = true;
        }
        assertTrue("index on the renamed column is recreated with the new name", aliasIndex);
        assertTrue("unrelated index kept", scoreIndex);
        assertTrue("the view object still exists", names(db.listObjects()).contains("kid_view"));

        // AUTOINCREMENT continues after the rebuild instead of restarting at 1
        long next = db.insertRow(db.meta("kid"), row("pid", 1L, "alias", "d"));
        assertEquals(4L, next);

        db.rebuild("kid", "score", null);
        m = db.meta("kid");
        assertEquals(Arrays.asList("id", "pid", "alias"), colNames(m));
        assertEquals(4, count("kid"));
        for (DbEngine.IndexInfo ix : db.indexes("kid")) assertFalse("index of dropped column is gone", ix.name.equals("kid_score"));
        assertEquals("foreign key still there after second rebuild", 1, db.foreignKeys("kid").size());
    }

    @Test
    public void rebuildFallbackWithCompositeKeyAndRollbackOnFailure() {
        db.run("CREATE TABLE e (s INTEGER, c INTEGER, g TEXT, x TEXT, PRIMARY KEY (s, c))", 1);
        db.run("INSERT INTO e VALUES (1,1,'A','p'),(1,2,'B','q')", 1);
        db.rebuild("e", "x", null);
        DbEngine.Meta m = db.meta("e");
        assertEquals(Arrays.asList("s", "c", "g"), colNames(m));
        assertEquals(Arrays.asList("s", "c"), m.pkCols);
        assertEquals(2, count("e"));
        db.rebuild("e", "g", "grade");
        assertEquals(Arrays.asList("s", "c", "grade"), colNames(db.meta("e")));

        try {
            db.rebuild("missing_table", "a", "b");
            fail();
        } catch (RuntimeException expected) {
            assertNotNull(expected.getMessage());
        }
        assertEquals("a failed rebuild leaves no temp table behind", Arrays.asList("e"), names(db.listObjects()));
    }

    @Test
    public void indexesCreateListDrop() {
        createKidSchema();
        db.createIndex("kid", "kid_multi", Arrays.asList("pid", "nick"), true);
        DbEngine.IndexInfo multi = null;
        for (DbEngine.IndexInfo ix : db.indexes("kid")) if (ix.name.equals("kid_multi")) multi = ix;
        assertNotNull(multi);
        assertTrue(multi.unique);
        assertEquals(Arrays.asList("pid", "nick"), multi.cols);
        assertFalse(multi.isAuto());

        db.dropIndex("kid_multi");
        for (DbEngine.IndexInfo ix : db.indexes("kid")) assertFalse(ix.name.equals("kid_multi"));
        try {
            db.createIndex("kid", "empty", new ArrayList<String>(), false);
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().toLowerCase().contains("column"));
        }
        db.run("CREATE TABLE u (e TEXT UNIQUE)", 1);
        assertTrue("constraint index is flagged as automatic", db.indexes("u").get(0).isAuto());
    }

    @Test
    public void uniqueIndexRejectsDuplicates() {
        db.run("CREATE TABLE t (a TEXT)", 1);
        db.run("INSERT INTO t VALUES ('x'),('x')", 1);
        try {
            db.createIndex("t", "t_a", Arrays.asList("a"), true);
            fail("existing duplicates must block a UNIQUE index");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("UNIQUE"));
        }
    }


    // ------------------------------------------------------------------ android_metadata and DUAL

    @Test
    public void newDatabasesHaveNoAndroidMetadataTable() {
        createStudent();
        assertEquals(0L, db.run("SELECT COUNT(*) FROM sqlite_master WHERE name = 'android_metadata'", 5).rows.get(0)[0]);
        assertFalse(names(db.listObjects()).contains("android_metadata"));
    }

    @Test
    public void androidMetadataFromOlderFilesIsHidden() {
        db.run("CREATE TABLE android_metadata (locale TEXT)", 1);
        db.run("INSERT INTO android_metadata VALUES ('en_US')", 1);
        createStudent();
        assertEquals(Arrays.asList("student"), names(db.listObjects()));
    }

    @Test
    public void dualBehavesLikeOracleAndIsNeverStored() throws Exception {
        DbEngine.Result r = db.run("SELECT dummy, 1 + 1 AS two FROM dual", 5);
        assertEquals("X", r.rows.get(0)[0]);
        assertEquals(2L, r.rows.get(0)[1]);
        assertEquals(1, db.run("SELECT 'Hello' AS greeting FROM dual", 5).rows.size());
        assertEquals("not written to the file", 0L, db.run("SELECT COUNT(*) FROM sqlite_master WHERE name = 'dual'", 5).rows.get(0)[0]);
        assertFalse(names(db.listObjects()).contains("dual"));

        Class.forName("org.sqlite.JDBC");
        Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try {
            ResultSet rs = c.createStatement().executeQuery("SELECT dummy FROM dual");
            assertTrue(rs.next());
            assertEquals("X", rs.getString(1));
            ResultSet tables = c.getMetaData().getTables(null, null, "%", new String[]{"TABLE"});
            while (tables.next()) assertFalse(tables.getString("TABLE_NAME").equalsIgnoreCase("dual"));
        } finally {
            c.close();
        }
    }

    @Test
    public void aUserTableNamedDualWinsOverTheBuiltIn() {
        db.close();
        SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(file, null);
        raw.execSQL("CREATE TABLE dual (dummy TEXT, extra INTEGER)");
        raw.execSQL("INSERT INTO dual VALUES ('mine', 42)");
        raw.close();
        db = new DbEngine(file);
        assertEquals(42L, db.run("SELECT extra FROM dual", 5).rows.get(0)[0]);
    }

    // ------------------------------------------------------------------ alterTable (full column editing)

    private void createItemSchema() {
        db.run("CREATE TABLE parent (id INTEGER PRIMARY KEY, name TEXT)", 1);
        db.run("CREATE TABLE item (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL UNIQUE, qty INTEGER DEFAULT 1 CHECK (qty >= 0),"
                + " price REAL, pid INTEGER REFERENCES parent(id) ON DELETE CASCADE, a TEXT, b TEXT, UNIQUE (a, b), CHECK (length(name) > 1))", 1);
        db.run("INSERT INTO parent VALUES (1, 'P')", 1);
        db.run("INSERT INTO item (name, qty, price, pid, a, b) VALUES ('ab', 2, 1.5, 1, 'x', 'y'), ('cd', NULL, 2.5, 1, 'x', 'z'), ('ef', 5, NULL, NULL, 'p', 'q')", 1);
    }

    private DbEngine.ColDef def(List<DbEngine.ColDef> defs, String name) {
        for (DbEngine.ColDef d : defs) if (name.equals(d.oldName)) return d;
        throw new AssertionError("no column " + name);
    }

    private List<String> constraintTexts(String table) {
        List<String> out = new ArrayList<>();
        for (DbEngine.TableConstraint t : db.tableConstraints(table)) out.add(t.text);
        return out;
    }

    private void assertInsertFails(String table, Object... kv) {
        try {
            db.insertRow(db.meta(table), row(kv));
            fail("insert should have been rejected");
        } catch (RuntimeException expected) {
            assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void describeColumnsReadsEverySingleColumnConstraint() {
        createItemSchema();
        List<DbEngine.ColDef> defs = db.describeColumns("item");
        assertTrue(def(defs, "id").pk);
        assertTrue(def(defs, "id").autoInc);
        assertTrue(def(defs, "name").notNull);
        assertTrue(def(defs, "name").unique);
        assertFalse("multi-column UNIQUE is not a column flag", def(defs, "a").unique);
        assertEquals("1", def(defs, "qty").dflt);
        assertEquals("parent", def(defs, "pid").fkTable);
        assertEquals("id", def(defs, "pid").fkColumn);
        assertEquals("CASCADE", def(defs, "pid").fkOnDelete);
    }

    @Test
    public void tableConstraintsListsChecksAndMultiColumnKeys() {
        createItemSchema();
        List<String> texts = constraintTexts("item");
        assertTrue(texts.contains("CHECK (qty >= 0)"));
        assertTrue(texts.contains("CHECK (length(name) > 1)"));
        assertTrue(texts.contains("UNIQUE (\"a\", \"b\")"));
    }

    @Test
    public void changeTypeAndMakeNotNullWithDefaultFillsExistingNulls() {
        createItemSchema();
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        DbEngine.ColDef qty = def(specs, "qty");
        qty.type = "REAL";
        qty.notNull = true;
        db.alterTable("item", specs, new HashSet<String>());

        DbEngine.Meta m = db.meta("item");
        assertEquals("REAL", m.col("qty").type);
        assertTrue(m.col("qty").notNull);
        DbEngine.Page p = db.page(m, "", "id", true, 10, 0);
        assertEquals(3, p.rows.size());
        assertEquals("existing value converted", 2.0, ((Number) p.rows.get(0)[2]).doubleValue(), 0.0);
        assertEquals("NULL replaced by the default", 1.0, ((Number) p.rows.get(1)[2]).doubleValue(), 0.0);
        assertEquals("other columns untouched", "cd", p.rows.get(1)[1]);
    }

    @Test
    public void alterKeepsEveryOtherConstraintWorking() {
        createItemSchema();
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        def(specs, "price").type = "NUMERIC";
        db.alterTable("item", specs, new HashSet<String>());

        assertInsertFails("item", "name", "ab");                 // UNIQUE kept
        assertInsertFails("item", "name", "x");                  // table CHECK kept
        assertInsertFails("item", "name", "zz", "qty", -5L);     // column CHECK kept
        assertInsertFails("item", "name", "yy", "a", "x", "b", "y"); // multi-column UNIQUE kept
        assertEquals("foreign key kept", 1, db.foreignKeys("item").size());
        assertEquals("CASCADE", db.foreignKeys("item").get(0).onDelete);
        assertEquals("AUTOINCREMENT continues", 4L, db.insertRow(db.meta("item"), row("name", "gh")));
        assertEquals(4, count("item"));
    }

    @Test
    public void renamingAColumnRewritesChecksAndIndexes() {
        createItemSchema();
        db.run("CREATE INDEX item_name_idx ON item (name)", 1);
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        def(specs, "name").name = "title";
        db.alterTable("item", specs, new HashSet<String>());

        assertTrue(constraintTexts("item").contains("CHECK (length(\"title\") > 1)"));
        assertInsertFails("item", "title", "x");
        boolean idx = false;
        for (DbEngine.IndexInfo ix : db.indexes("item")) if (ix.name.equals("item_name_idx") && ix.cols.equals(Arrays.asList("title"))) idx = true;
        assertTrue("index follows the renamed column", idx);
        assertEquals("ab", db.page(db.meta("item"), "", "id", true, 1, 0).rows.get(0)[1]);
    }

    @Test
    public void makingAColumnNotNullOverNullDataFailsAndChangesNothing() {
        createItemSchema();
        String before = db.meta("item").sql;
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        def(specs, "price").notNull = true; // row 'ef' has NULL price and no default is given
        try {
            db.alterTable("item", specs, new HashSet<String>());
            fail("NULL data must block NOT NULL");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("NOT NULL"));
        }
        assertEquals("table definition untouched", before, db.meta("item").sql);
        assertEquals(3, count("item"));
        for (String n : names(db.listObjects())) assertFalse("no temp table left behind: " + n, n.startsWith("__np_alter"));
    }

    @Test
    public void duplicateDataBlocksANewUniqueOrPrimaryKey() {
        createItemSchema();
        db.run("INSERT INTO item (name, qty) VALUES ('gh', 5)", 1);
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        def(specs, "qty").unique = true; // qty 5 appears twice
        try {
            db.alterTable("item", specs, new HashSet<String>());
            fail();
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("UNIQUE"));
        }
        assertEquals(4, count("item"));
        assertFalse(db.describeColumns("item").get(2).unique);
    }

    @Test
    public void changingThePrimaryKey() {
        createItemSchema();
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        def(specs, "id").pk = false;
        def(specs, "id").autoInc = false;
        def(specs, "name").pk = true;
        db.alterTable("item", specs, new HashSet<String>());
        DbEngine.Meta m = db.meta("item");
        assertEquals(Arrays.asList("name"), m.pkCols);
        assertEquals(3, count("item"));
    }

    @Test
    public void removingATableConstraint() {
        createItemSchema();
        assertInsertFails("item", "name", "x");
        Set<String> remove = new HashSet<>();
        remove.add("CHECK (length(name) > 1)");
        db.alterTable("item", db.describeColumns("item"), remove);
        assertFalse(constraintTexts("item").contains("CHECK (length(name) > 1)"));
        assertTrue("other constraints stay", constraintTexts("item").contains("CHECK (qty >= 0)"));
        db.insertRow(db.meta("item"), row("name", "x"));
        assertEquals(4, count("item"));
    }

    @Test
    public void droppingAColumnUsedByAConstraintIsRefusedUntilTheConstraintIsRemoved() {
        createItemSchema();
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        for (int i = 0; i < specs.size(); i++) if ("a".equals(specs.get(i).oldName)) { specs.remove(i); break; }
        try {
            db.alterTable("item", specs, new HashSet<String>());
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("UNIQUE"));
            assertTrue(expected.getMessage().contains("Remove that constraint first"));
        }
        assertEquals("nothing changed", 7, db.meta("item").cols.size());
        Set<String> remove = new HashSet<>();
        remove.add("UNIQUE (\"a\", \"b\")");
        db.alterTable("item", specs, remove);
        assertEquals(Arrays.asList("id", "name", "qty", "price", "pid", "b"), colNames(db.meta("item")));
        assertEquals(3, count("item"));
    }

    @Test
    public void foreignKeysAreSwitchedOffWhileRebuildingSoChildRowsSurvive() {
        createItemSchema();
        db.run("PRAGMA foreign_keys = ON", 1);
        assertEquals(1L, db.run("PRAGMA foreign_keys", 1).rows.get(0)[0]);
        List<DbEngine.ColDef> specs = db.describeColumns("parent");
        def(specs, "name").type = "VARCHAR(40)";
        db.alterTable("parent", specs, new HashSet<String>());
        assertEquals("ON DELETE CASCADE must not have wiped the children", 3, count("item"));
        assertEquals("setting restored", 1L, db.run("PRAGMA foreign_keys", 1).rows.get(0)[0]);
        assertEquals("VARCHAR(40)", db.meta("parent").col("name").type);
    }

    @Test
    public void addingColumnsWithFullConstraintsAndReordering() {
        createItemSchema();
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        DbEngine.ColDef tag = new DbEngine.ColDef();
        tag.name = "tag";
        tag.type = "TEXT";
        tag.unique = true;
        tag.check = "length(tag) <= 5";
        specs.add(tag);
        DbEngine.ColDef moved = specs.remove(1); // move "name" to the end
        specs.add(moved);
        db.alterTable("item", specs, new HashSet<String>());

        List<String> cols = colNames(db.meta("item"));
        assertEquals("id", cols.get(0));
        assertEquals("name", cols.get(cols.size() - 1));
        assertTrue(cols.contains("tag"));
        assertEquals(3, count("item"));
        db.run("UPDATE item SET tag = 't1' WHERE id = 1", 1);
        db.run("UPDATE item SET tag = 't2' WHERE id = 2", 1);
        try {
            db.run("UPDATE item SET tag = 't1' WHERE id = 3", 1);
            fail("UNIQUE on the new column");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("UNIQUE"));
        }
        try {
            db.run("UPDATE item SET tag = 'toolongvalue' WHERE id = 3", 1);
            fail("CHECK on the new column");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().toUpperCase().contains("CHECK"));
        }
    }

    @Test
    public void foreignKeyCanBeAddedAndRemovedFromAColumn() {
        createItemSchema();
        db.run("CREATE TABLE tags (id INTEGER PRIMARY KEY)", 1);
        db.run("INSERT INTO tags VALUES (1)", 1);
        List<DbEngine.ColDef> specs = db.describeColumns("parent");
        DbEngine.ColDef name = def(specs, "name");
        name.type = "INTEGER";
        name.fkTable = "tags";
        name.fkColumn = "id";
        name.fkOnDelete = "SET NULL";
        db.run("UPDATE parent SET name = NULL", 1);
        db.alterTable("parent", specs, new HashSet<String>());
        assertEquals(1, db.foreignKeys("parent").size());
        assertEquals("SET NULL", db.foreignKeys("parent").get(0).onDelete);

        specs = db.describeColumns("parent");
        def(specs, "name").fkTable = "";
        def(specs, "name").fkColumn = "";
        def(specs, "name").fkOnDelete = "";
        db.alterTable("parent", specs, new HashSet<String>());
        assertEquals(0, db.foreignKeys("parent").size());
    }

    @Test
    public void alterKeepsWithoutRowidAndWorksWithDependentViews() {
        db.run("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT) WITHOUT ROWID", 1);
        db.run("INSERT INTO kv VALUES ('a', '1')", 1);
        db.run("CREATE VIEW kv_view AS SELECT k, v FROM kv", 1);
        List<DbEngine.ColDef> specs = db.describeColumns("kv");
        def(specs, "v").type = "INTEGER";
        db.alterTable("kv", specs, new HashSet<String>());
        assertFalse("WITHOUT ROWID is preserved", db.meta("kv").hasRowid);
        assertEquals(1L, db.run("SELECT v FROM kv_view", 5).rows.get(0)[0]);
    }

    @Test
    public void viewsAndBadSpecsAreRejected() {
        createItemSchema();
        db.run("CREATE VIEW v AS SELECT id FROM item", 1);
        try {
            db.alterTable("v", new ArrayList<DbEngine.ColDef>(), new HashSet<String>());
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Views"));
        }
        List<DbEngine.ColDef> specs = db.describeColumns("item");
        specs.get(1).name = specs.get(2).name; // duplicate names
        try {
            db.alterTable("item", specs, new HashSet<String>());
            fail();
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Duplicate"));
        }
        assertEquals("a refused alter changes nothing", 7, db.meta("item").cols.size());
    }

    // ------------------------------------------------------------------ JDBC <-> manager

    @Test
    public void jdbcAndDatabaseManagerShareTheSameFile() throws Exception {
        db.createTable("shared", Arrays.asList(col("id", "INTEGER", true, true, false, false, ""), col("who", "TEXT", false, false, false, false, "")));
        db.insertRow(db.meta("shared"), row("who", "from-manager"));

        Class.forName("org.sqlite.JDBC");
        String url = "jdbc:sqlite:" + file.getAbsolutePath();
        Connection c = DriverManager.getConnection(url);
        try {
            Statement st = c.createStatement();
            ResultSet rs = st.executeQuery("SELECT who FROM shared");
            assertTrue(rs.next());
            assertEquals("from-manager", rs.getString(1));
            assertEquals(1, st.executeUpdate("INSERT INTO shared (who) VALUES ('from-jdbc')"));
            st.executeUpdate("CREATE TABLE made_by_jdbc (x INTEGER)");
            st.close();
        } finally {
            c.close();
        }
        assertEquals(2, count("shared"));
        assertTrue(names(db.listObjects()).contains("made_by_jdbc"));
        assertEquals("from-jdbc", db.page(db.meta("shared"), "", "id", true, 10, 0).rows.get(1)[1]);
    }

    @Test
    public void jdbcDriverIsRegistered() throws Exception {
        com.example.npjava.jdbc.SqliteJdbcDriver.register();
        com.example.npjava.jdbc.SqliteJdbcDriver.register(); // idempotent
        int found = 0;
        java.util.Enumeration<java.sql.Driver> e = DriverManager.getDrivers();
        while (e.hasMoreElements()) {
            if (e.nextElement() instanceof com.example.npjava.jdbc.SqliteJdbcDriver) found++;
        }
        assertEquals("exactly one driver instance is registered", 1, found);
    }

    @Test
    public void databaseManagerCanReadWhileJdbcTransactionIsOpen() throws Exception {
        db.run("CREATE TABLE t (a INTEGER)", 1);
        db.run("INSERT INTO t VALUES (1)", 1);
        Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try {
            c.setAutoCommit(false);
            c.createStatement().executeUpdate("INSERT INTO t VALUES (2)");
            assertEquals("manager sees only committed rows", 1, count("t"));
            c.commit();
            assertEquals(2, count("t"));
        } finally {
            c.close();
        }
    }

    // ------------------------------------------------------------------ stress

    @Test(timeout = 120000)
    public void stressTwentyThousandRows() {
        db.createTable("big", Arrays.asList(col("id", "INTEGER", true, false, false, false, ""), col("g", "INTEGER", false, false, false, false, ""),
                col("p", "TEXT", false, false, false, false, "")));
        DbEngine.Meta m = db.meta("big");
        db.run("BEGIN", 1);
        for (int i = 1; i <= 20000; i++) db.insertRow(m, row("id", (long) i, "g", (long) (i % 10), "p", "payload-" + i));
        db.run("COMMIT", 1);
        assertEquals(20000, count("big"));
        assertEquals(2000, db.count("big", "g = 4"));
        DbEngine.Page last = db.page(m, "", "id", true, 50, 19950);
        assertEquals(50, last.rows.size());
        assertEquals(20000L, last.rows.get(49)[0]);
        assertEquals(20000L, db.run("SELECT MAX(id) FROM big", 5).rows.get(0)[0]);
        assertEquals(10000, db.run("DELETE FROM big WHERE id % 2 = 0", 5).affected);
        assertEquals(10000, count("big"));
        db.run("VACUUM", 1);
        assertEquals(10000, count("big"));
    }

    @Test
    public void databaseFileCanBeDeletedAndRecreated() {
        createStudent();
        db.insertRow(db.meta("student"), row("name", "A"));
        db.close();
        assertTrue(file.length() > 0);
        assertTrue(SQLiteDatabase.deleteDatabase(file));
        assertFalse(file.exists());
        db = new DbEngine(file);
        assertTrue("fresh database starts empty", db.listObjects().isEmpty());
        createStudent();
        assertEquals(1, db.listObjects().size());
    }
}
