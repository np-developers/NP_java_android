import java.math.BigDecimal;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Date;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * NP Java SQLite JDBC self test.
 * Paste this file into the NP Java app as Main.java and press Run.
 * Every check prints PASS or FAIL; the summary is printed at the very end.
 */
public class Main {

    static int pass = 0, fail = 0;
    static List<String> failures = new ArrayList<String>();

    interface Body { void run() throws Exception; }

    static final String URL = "jdbc:sqlite:np_selftest.db";

    // ------------------------------------------------------------------ tiny test framework

    static void section(String title) {
        System.out.println();
        System.out.println("== " + title + " ==");
    }

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
            System.out.println("PASS  " + name);
        } else {
            fail++;
            failures.add(name);
            System.out.println("FAIL  " + name);
        }
    }

    static void eq(String name, Object actual, Object expected) {
        boolean ok = (actual == null) ? expected == null : actual.equals(expected);
        if (ok) {
            pass++;
            System.out.println("PASS  " + name);
        } else {
            fail++;
            String msg = name + "   (got <" + actual + ">, expected <" + expected + ">)";
            failures.add(msg);
            System.out.println("FAIL  " + msg);
        }
    }

    /** Body must throw an SQLException (or subclass). */
    static void sqlError(String name, Body b) {
        try {
            b.run();
            fail++;
            failures.add(name + "   (no exception)");
            System.out.println("FAIL  " + name + "   (no exception thrown)");
        } catch (SQLException e) {
            pass++;
            System.out.println("PASS  " + name + "   [" + firstLine(e.getMessage()) + "]");
        } catch (Throwable t) {
            fail++;
            failures.add(name + "   (wrong exception " + t.getClass().getName() + ")");
            System.out.println("FAIL  " + name + "   (wrong exception: " + t + ")");
        }
    }

    static void crash(String name, Throwable t) {
        fail++;
        failures.add(name + "   (CRASH " + t + ")");
        System.out.println("FAIL  " + name + "   CRASH: " + t);
    }

    static String firstLine(String s) {
        if (s == null) return "null";
        int i = s.indexOf('\n');
        s = i >= 0 ? s.substring(0, i) : s;
        return s.length() > 90 ? s.substring(0, 90) + "..." : s;
    }

    static long count(Connection c, String table) throws SQLException {
        Statement st = c.createStatement();
        try {
            ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table);
            rs.next();
            return rs.getLong(1);
        } finally {
            st.close();
        }
    }

    static void exec(Connection c, String sql) throws SQLException {
        Statement st = c.createStatement();
        try {
            st.executeUpdate(sql);
        } finally {
            st.close();
        }
    }

    // ------------------------------------------------------------------ main

    public static void main(String[] args) {
        long t0 = System.currentTimeMillis();
        System.out.println("NP Java SQLite JDBC self test");
        System.out.println("vm: " + System.getProperty("java.vm.name") + "  os: " + System.getProperty("os.version"));

        Connection con = null;
        try {
            con = testDriver();
            testBasicSql(con);
            testTypes(con);
            testPrepared(con);
            testResultSetNavigation(con);
            testErrors(con);
            testMetadata(con);
            testTransactions(con);
            testPersistenceAndModes();
            testConcurrency();
            testLargeData(con);
        } catch (Throwable t) {
            crash("test run aborted", t);
            t.printStackTrace(System.out);
        } finally {
            try {
                if (con != null) {
                    cleanup(con);
                    con.close();
                }
            } catch (Throwable ignored) {
            }
        }

        System.out.println();
        System.out.println("================ SUMMARY ================");
        System.out.println("passed: " + pass + "   failed: " + fail + "   time: " + (System.currentTimeMillis() - t0) + " ms");
        if (fail == 0) {
            System.out.println("RESULT: ALL TESTS PASSED");
        } else {
            System.out.println("RESULT: " + fail + " FAILED");
            for (String f : failures) System.out.println(" - " + f);
        }
    }

    static void cleanup(Connection con) throws SQLException {
        String[] drops = {"np_big", "np_conc", "np_child", "np_parent", "np_enroll", "np_tx", "np_types",
                "np_batch", "np_student", "np_nav", "np_multi", "np_fk_child", "np_fk_parent"};
        for (String t : drops) exec(con, "DROP TABLE IF EXISTS " + t);
        exec(con, "DROP VIEW IF EXISTS np_view");
    }

    // ------------------------------------------------------------------ 1. driver

    static Connection testDriver() throws Exception {
        section("1. Driver registration and connection");
        try {
            Class.forName("org.sqlite.JDBC");
            check("Class.forName(\"org.sqlite.JDBC\") works", true);
        } catch (Throwable t) {
            check("Class.forName(\"org.sqlite.JDBC\") works", false);
        }

        Driver d = DriverManager.getDriver(URL);
        check("DriverManager finds a driver for jdbc:sqlite:", d != null);
        check("driver.acceptsURL(sqlite)", d.acceptsURL(URL));
        check("driver.acceptsURL(mysql) is false", !d.acceptsURL("jdbc:mysql://x/y"));
        sqlError("DriverManager rejects jdbc:mysql url", new Body() {
            public void run() throws Exception { DriverManager.getConnection("jdbc:mysql://localhost/x"); }
        });

        Connection con = DriverManager.getConnection(URL);
        check("getConnection returns a connection", con != null);
        check("isClosed() false", !con.isClosed());
        check("isValid(1) true", con.isValid(1));
        check("autoCommit default true", con.getAutoCommit());
        Connection other = DriverManager.getConnection(URL);
        check("each getConnection is a new object", other != con);
        other.close();
        check("closing one connection keeps the other open", !con.isClosed());

        DatabaseMetaData md = con.getMetaData();
        eq("product name", md.getDatabaseProductName(), "SQLite");
        check("product version looks like 3.x", md.getDatabaseProductVersion().startsWith("3."));
        System.out.println("INFO  SQLite version " + md.getDatabaseProductVersion() + ", driver " + md.getDriverName() + " " + md.getDriverVersion());
        eq("metadata.getURL", md.getURL(), URL);
        check("metadata.getConnection is same connection", md.getConnection() == con);
        check("supportsTransactions", md.supportsTransactions());

        cleanup(con);
        return con;
    }

    // ------------------------------------------------------------------ 2. basic SQL

    static void testBasicSql(Connection con) throws Exception {
        section("2. Basic SQL (DDL, DML, queries)");
        Statement st = con.createStatement();

        eq("CREATE TABLE returns 0", st.executeUpdate(
                "CREATE TABLE np_student (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, "
                        + "age INTEGER DEFAULT 18, email TEXT UNIQUE, score REAL)"), 0);
        eq("INSERT returns 1", st.executeUpdate("INSERT INTO np_student (name, age, email, score) VALUES ('Asha', 20, 'a@x.com', 91.5)"), 1);
        eq("generated key after insert = 1", keyOf(st), 1L);
        eq("multi-row INSERT returns 3", st.executeUpdate(
                "INSERT INTO np_student (name, age, email, score) VALUES ('Bob', 22, 'b@x.com', 70), ('Cara', 19, 'c@x.com', 88.25), ('Dev', 25, NULL, NULL)"), 3);
        eq("generated key after multi-row insert = 4", keyOf(st), 4L);
        eq("UPDATE returns affected rows (2)", st.executeUpdate("UPDATE np_student SET age = age + 1 WHERE age >= 22"), 2);
        eq("UPDATE no match returns 0", st.executeUpdate("UPDATE np_student SET age = 1 WHERE id = 999"), 0);
        eq("row count", count(con, "np_student"), 4L);

        ResultSet rs = st.executeQuery("SELECT id, name, age, email, score FROM np_student ORDER BY id");
        List<String> names = new ArrayList<String>();
        while (rs.next()) names.add(rs.getString("name"));
        eq("SELECT order", names, Arrays.asList("Asha", "Bob", "Cara", "Dev"));
        rs.close();

        rs = st.executeQuery("SELECT * FROM np_student WHERE id = 1");
        check("next() true", rs.next());
        eq("getInt(1)", rs.getInt(1), 1);
        eq("getString by label (case-insensitive)", rs.getString("NAME"), "Asha");
        eq("getDouble", rs.getDouble("score"), 91.5);
        eq("getObject(id) is Long", rs.getObject("id").getClass().getName(), "java.lang.Long");
        eq("getObject(score) is Double", rs.getObject("score").getClass().getName(), "java.lang.Double");
        eq("getObject(name) is String", rs.getObject("name").getClass().getName(), "java.lang.String");
        eq("findColumn(email)", rs.findColumn("email"), 4);
        check("no second row", !rs.next());
        rs.close();

        rs = st.executeQuery("SELECT email, score FROM np_student WHERE name = 'Dev'");
        rs.next();
        check("NULL string -> null", rs.getString("email") == null);
        check("wasNull() after NULL", rs.wasNull());
        eq("NULL double -> 0.0", rs.getDouble("score"), 0.0);
        check("wasNull() after NULL double", rs.wasNull());
        check("getObject(NULL) -> null", rs.getObject(1) == null);
        rs.close();

        rs = st.executeQuery("SELECT id AS student_id, UPPER(name) AS shout, age * 2 AS dbl FROM np_student WHERE id = 1");
        ResultSetMetaData m = rs.getMetaData();
        eq("meta column count", m.getColumnCount(), 3);
        eq("meta label 1 (alias)", m.getColumnLabel(1), "student_id");
        eq("meta name 2 (alias)", m.getColumnName(2), "shout");
        eq("meta type 1 INTEGER", m.getColumnTypeName(1), "INTEGER");
        eq("meta type 2 TEXT", m.getColumnTypeName(2), "TEXT");
        rs.next();
        eq("expression result", rs.getInt("dbl"), 40);
        eq("function result", rs.getString("shout"), "ASHA");
        rs.close();

        check("execute(SELECT) returns true", st.execute("SELECT 1"));
        check("getResultSet after SELECT not null", st.getResultSet() != null);
        eq("getUpdateCount after SELECT = -1", st.getUpdateCount(), -1);
        check("execute(INSERT) returns false", !st.execute("INSERT INTO np_student (name) VALUES ('Eve')"));
        eq("getUpdateCount after INSERT = 1", st.getUpdateCount(), 1);
        check("getResultSet after INSERT is null", st.getResultSet() == null);

        rs = st.executeQuery("SELECT COUNT(*) FROM np_student;");
        rs.next();
        eq("trailing semicolon accepted", rs.getInt(1), 5);
        rs.close();

        exec(con, "DROP TABLE IF EXISTS np_multi");
        st.executeUpdate("CREATE TABLE np_multi (a INTEGER); INSERT INTO np_multi VALUES (1); INSERT INTO np_multi VALUES (2); INSERT INTO np_multi VALUES (3)");
        eq("several statements in one call", count(con, "np_multi"), 3L);
        st.executeUpdate("INSERT INTO np_multi VALUES ('a;b'); INSERT INTO np_multi VALUES (5) -- trailing; comment");
        eq("semicolon inside string literal is not a separator", count(con, "np_multi"), 5L);

        rs = st.executeQuery("SELECT name FROM np_student WHERE name = 'x'");
        check("empty result: next() false", !rs.next());
        rs.close();

        exec(con, "DELETE FROM np_student WHERE name = 'Eve'");
        eq("DELETE returns count", st.executeUpdate("DELETE FROM np_multi WHERE a = 1"), 1);
        st.close();
        check("statement.isClosed() after close", st.isClosed());
    }

    static Long keyOf(Statement st) throws SQLException {
        ResultSet k = st.getGeneratedKeys();
        try {
            return k.next() ? Long.valueOf(k.getLong(1)) : null;
        } finally {
            k.close();
        }
    }

    // ------------------------------------------------------------------ 3. types

    static void testTypes(Connection con) throws Exception {
        section("3. Data types");
        exec(con, "DROP TABLE IF EXISTS np_types");
        exec(con, "CREATE TABLE np_types (id INTEGER PRIMARY KEY, t TEXT, i INTEGER, r REAL, b BLOB, n NUMERIC, d TEXT, ts TEXT, flag INTEGER)");

        String uni = "\u0A28\u0AAE\u0AB8\u0ACD\u0AA4\u0AC7 \uD83D\uDE00 \u65E5\u672C\u8A9E it's \"quoted\" ; -- /* x */";
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 100000; i++) big.append((char) ('a' + (i % 26)));
        byte[] allBytes = new byte[256];
        for (int i = 0; i < 256; i++) allBytes[i] = (byte) i;
        byte[] bigBlob = new byte[100000];
        for (int i = 0; i < bigBlob.length; i++) bigBlob[i] = (byte) (i * 31);

        PreparedStatement ps = con.prepareStatement("INSERT INTO np_types (id, t, i, r, b, n, d, ts, flag) VALUES (?,?,?,?,?,?,?,?,?)");
        ps.setInt(1, 1); ps.setString(2, uni); ps.setLong(3, Long.MAX_VALUE); ps.setDouble(4, 0.1 + 0.2);
        ps.setBytes(5, allBytes); ps.setBigDecimal(6, new BigDecimal("12345.5"));
        ps.setDate(7, Date.valueOf("2024-02-29")); ps.setTimestamp(8, Timestamp.valueOf("2024-02-29 13:45:10.5")); ps.setBoolean(9, true);
        eq("insert typed row", ps.executeUpdate(), 1);

        ps.setInt(1, 2); ps.setString(2, big.toString()); ps.setLong(3, Long.MIN_VALUE); ps.setDouble(4, 1e308);
        ps.setBytes(5, bigBlob); ps.setNull(6, java.sql.Types.NUMERIC); ps.setString(7, ""); ps.setNull(8, java.sql.Types.VARCHAR); ps.setBoolean(9, false);
        eq("insert extreme row", ps.executeUpdate(), 1);

        ps.setInt(1, 3); ps.setString(2, ""); ps.setInt(3, -1); ps.setDouble(4, -0.5); ps.setBytes(5, new byte[0]);
        ps.setObject(6, Integer.valueOf(7)); ps.setObject(7, "x"); ps.setObject(8, "y"); ps.setObject(9, Boolean.TRUE);
        eq("insert third row (setObject)", ps.executeUpdate(), 1);
        ps.close();

        Statement st = con.createStatement();
        ResultSet rs = st.executeQuery("SELECT * FROM np_types ORDER BY id");
        rs.next();
        eq("unicode/emoji/quotes round trip", rs.getString("t"), uni);
        eq("Long.MAX_VALUE", rs.getLong("i"), Long.MAX_VALUE);
        eq("0.1+0.2 exact double", rs.getDouble("r"), 0.1 + 0.2);
        check("blob 0..255 round trip", Arrays.equals(rs.getBytes("b"), allBytes));
        check("NUMERIC 12345.5 as BigDecimal", rs.getBigDecimal("n").doubleValue() == 12345.5);
        eq("getDate", rs.getDate("d").toString(), "2024-02-29");
        eq("getTimestamp", rs.getTimestamp("ts").toString(), "2024-02-29 13:45:10.5");
        check("getBoolean true", rs.getBoolean("flag"));
        eq("int column read with getString", rs.getString("flag"), "1");

        rs.next();
        eq("100k character string length", rs.getString("t").length(), 100000);
        eq("100k character string content", rs.getString("t"), big.toString());
        eq("Long.MIN_VALUE", rs.getLong("i"), Long.MIN_VALUE);
        eq("1e308", rs.getDouble("r"), 1e308);
        check("100KB blob round trip", Arrays.equals(rs.getBytes("b"), bigBlob));
        check("NULL BigDecimal", rs.getBigDecimal("n") == null);
        eq("empty string stored as empty (not NULL)", rs.getString("d"), "");
        check("getBoolean false", !rs.getBoolean("flag"));

        rs.next();
        eq("empty string row", rs.getString("t"), "");
        eq("negative int", rs.getInt("i"), -1);
        eq("negative double", rs.getDouble("r"), -0.5);
        eq("empty blob length", rs.getBytes("b").length, 0);
        eq("setObject(Integer) read back", rs.getInt("n"), 7);
        eq("setObject(String)", rs.getString("d"), "x");
        check("setObject(Boolean) read back", rs.getBoolean("flag"));
        rs.close();

        // type strictness: reading text as number
        rs = st.executeQuery("SELECT 'abc' AS s, '42' AS n, '3.5' AS f, 'true' AS b");
        rs.next();
        eq("text '42' read as int", rs.getInt("n"), 42);
        eq("text '3.5' read as double", rs.getDouble("f"), 3.5);
        check("text 'true' read as boolean", rs.getBoolean("b"));
        final ResultSet bad = rs;
        sqlError("text 'abc' read as int throws", new Body() {
            public void run() throws Exception { bad.getInt("s"); }
        });
        rs.close();

        rs = st.executeQuery("SELECT typeof(i), typeof(r), typeof(b), typeof(t), typeof(n) FROM np_types WHERE id = 1");
        rs.next();
        eq("typeof columns", rs.getString(1) + "," + rs.getString(2) + "," + rs.getString(3) + "," + rs.getString(4) + "," + rs.getString(5),
                "integer,real,blob,text,real");
        rs.close();
        st.close();
    }

    // ------------------------------------------------------------------ 4. prepared statements

    static void testPrepared(Connection con) throws Exception {
        section("4. PreparedStatement and batches");
        PreparedStatement ps = con.prepareStatement("SELECT name FROM np_student WHERE age > ? AND name LIKE ? ORDER BY id LIMIT ?");
        ps.setInt(1, 18); ps.setString(2, "%a%"); ps.setInt(3, 2);
        ResultSet rs = ps.executeQuery();
        List<String> got = new ArrayList<String>();
        while (rs.next()) got.add(rs.getString(1));
        eq("typed parameters incl. LIMIT ?", got, Arrays.asList("Asha", "Cara"));
        rs.close();

        ps.setInt(1, 100);
        rs = ps.executeQuery();
        check("reuse with new parameter -> empty", !rs.next());
        rs.close();

        ps.clearParameters();
        ps.setInt(1, 0); ps.setString(2, "%"); ps.setInt(3, 100);
        rs = ps.executeQuery();
        int n = 0;
        while (rs.next()) n++;
        eq("reuse again -> all rows", n, 4);
        rs.close();
        ps.close();

        PreparedStatement q = con.prepareStatement("SELECT '?' AS lit, ? AS p -- ? in comment");
        q.setString(1, "val");
        rs = q.executeQuery();
        rs.next();
        eq("? inside string literal is not a parameter", rs.getString("lit"), "?");
        eq("real parameter bound", rs.getString("p"), "val");
        rs.close();
        final PreparedStatement q2 = q;
        sqlError("parameter index 2 out of range", new Body() {
            public void run() throws Exception { q2.setInt(2, 1); }
        });
        sqlError("parameter index 0 out of range", new Body() {
            public void run() throws Exception { q2.setInt(0, 1); }
        });
        q.close();

        PreparedStatement inj = con.prepareStatement("SELECT COUNT(*) FROM np_student WHERE name = ?");
        inj.setString(1, "x' OR '1'='1");
        rs = inj.executeQuery();
        rs.next();
        eq("quote in parameter is data, not SQL", rs.getInt(1), 0);
        rs.close();
        inj.close();

        exec(con, "DROP TABLE IF EXISTS np_batch");
        exec(con, "CREATE TABLE np_batch (id INTEGER PRIMARY KEY, v TEXT)");
        PreparedStatement b = con.prepareStatement("INSERT INTO np_batch (id, v) VALUES (?, ?)");
        for (int i = 1; i <= 1000; i++) {
            b.setInt(1, i);
            b.setString(2, "row" + i);
            b.addBatch();
        }
        int[] counts = b.executeBatch();
        eq("batch result length", counts.length, 1000);
        boolean allOne = true;
        for (int c : counts) if (c != 1) allOne = false;
        check("every batch count is 1", allOne);
        eq("batch rows stored", count(con, "np_batch"), 1000L);

        b.setInt(1, 5000); b.setString(2, "ok"); b.addBatch();
        b.setInt(1, 5001); b.setString(2, "ok"); b.addBatch();
        b.setInt(1, 10); b.setString(2, "DUPLICATE KEY"); b.addBatch();
        b.setInt(1, 5002); b.setString(2, "never"); b.addBatch();
        try {
            b.executeBatch();
            check("failing batch throws BatchUpdateException", false);
        } catch (BatchUpdateException e) {
            check("failing batch throws BatchUpdateException", true);
            eq("update counts before failure", e.getUpdateCounts().length, 2);
        }
        eq("failed batch is rolled back as a whole", count(con, "np_batch"), 1000L);
        eq("batch can be reused after failure", b.executeBatch().length, 0);
        b.close();

        Statement sb = con.createStatement();
        sb.addBatch("INSERT INTO np_batch VALUES (7001, 'a')");
        sb.addBatch("INSERT INTO np_batch VALUES (7002, 'b')");
        sb.addBatch("UPDATE np_batch SET v = 'z' WHERE id = 7001");
        int[] sc = sb.executeBatch();
        eq("Statement batch length", sc.length, 3);
        eq("Statement batch rows", count(con, "np_batch"), 1002L);
        sb.close();
    }

    // ------------------------------------------------------------------ 5. result set navigation

    static void testResultSetNavigation(Connection con) throws Exception {
        section("5. ResultSet navigation");
        exec(con, "DROP TABLE IF EXISTS np_nav");
        exec(con, "CREATE TABLE np_nav (n INTEGER)");
        for (int i = 1; i <= 5; i++) exec(con, "INSERT INTO np_nav VALUES (" + i + ")");
        Statement st = con.createStatement();
        ResultSet rs = st.executeQuery("SELECT n FROM np_nav ORDER BY n");
        check("isBeforeFirst initially", rs.isBeforeFirst());
        eq("getRow before first = 0", rs.getRow(), 0);
        rs.next();
        check("isFirst after next", rs.isFirst());
        eq("getRow = 1", rs.getRow(), 1);
        check("last()", rs.last());
        check("isLast", rs.isLast());
        eq("last value", rs.getInt(1), 5);
        eq("getRow at last", rs.getRow(), 5);
        check("next past last false", !rs.next());
        check("isAfterLast", rs.isAfterLast());
        check("previous() from after-last", rs.previous());
        eq("value after previous", rs.getInt(1), 5);
        check("absolute(2)", rs.absolute(2));
        eq("absolute(2) value", rs.getInt(1), 2);
        check("absolute(-1) = last", rs.absolute(-1));
        eq("absolute(-1) value", rs.getInt(1), 5);
        check("relative(-2)", rs.relative(-2));
        eq("relative(-2) value", rs.getInt(1), 3);
        check("first()", rs.first());
        eq("first value", rs.getInt(1), 1);
        check("absolute(99) false", !rs.absolute(99));
        rs.beforeFirst();
        int total = 0;
        while (rs.next()) total += rs.getInt(1);
        eq("sum after beforeFirst()", total, 15);
        rs.close();
        check("rs.isClosed()", rs.isClosed());

        st.setMaxRows(3);
        rs = st.executeQuery("SELECT n FROM np_nav ORDER BY n");
        int rows = 0;
        while (rs.next()) rows++;
        eq("setMaxRows(3)", rows, 3);
        rs.close();
        st.setMaxRows(0);

        rs = st.executeQuery("SELECT n FROM np_nav WHERE n > 100");
        check("empty: first() false", !rs.first());
        check("empty: isBeforeFirst false", !rs.isBeforeFirst());
        eq("empty: metadata still available", rs.getMetaData().getColumnCount(), 1);
        rs.close();

        rs = st.executeQuery("SELECT n FROM np_nav");
        eq("rs.getStatement() is the statement", rs.getStatement() == st, true);
        rs.close();
        st.close();
    }

    // ------------------------------------------------------------------ 6. errors

    static void testErrors(final Connection con) throws Exception {
        section("6. Error handling");
        final Statement st = con.createStatement();
        sqlError("syntax error", new Body() {
            public void run() throws Exception { st.execute("SELEC * FROM np_student"); }
        });
        sqlError("syntax error in query", new Body() {
            public void run() throws Exception { st.executeQuery("SELECT FROM WHERE"); }
        });
        sqlError("no such table", new Body() {
            public void run() throws Exception { st.executeQuery("SELECT * FROM does_not_exist"); }
        });
        sqlError("no such column", new Body() {
            public void run() throws Exception { st.executeQuery("SELECT nope FROM np_student"); }
        });
        sqlError("UNIQUE violation", new Body() {
            public void run() throws Exception { st.executeUpdate("INSERT INTO np_student (name, email) VALUES ('Z', 'a@x.com')"); }
        });
        try {
            st.executeUpdate("INSERT INTO np_student (name, email) VALUES ('Z', 'a@x.com')");
        } catch (SQLException e) {
            eq("constraint violation SQLState", e.getSQLState(), "23000");
        }
        sqlError("NOT NULL violation", new Body() {
            public void run() throws Exception { st.executeUpdate("INSERT INTO np_student (name) VALUES (NULL)"); }
        });
        sqlError("PRIMARY KEY violation", new Body() {
            public void run() throws Exception { st.executeUpdate("INSERT INTO np_student (id, name) VALUES (1, 'dup')"); }
        });
        sqlError("executeQuery on INSERT", new Body() {
            public void run() throws Exception { st.executeQuery("INSERT INTO np_student (name) VALUES ('q')"); }
        });
        sqlError("empty SQL", new Body() {
            public void run() throws Exception { st.execute("   "); }
        });
        sqlError("null SQL", new Body() {
            public void run() throws Exception { st.execute(null); }
        });
        sqlError("commit in auto-commit mode", new Body() {
            public void run() throws Exception { con.commit(); }
        });
        sqlError("rollback in auto-commit mode", new Body() {
            public void run() throws Exception { con.rollback(); }
        });

        // failed statement must not poison the connection
        ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM np_student");
        rs.next();
        check("connection still usable after errors", rs.getInt(1) >= 4);
        rs.close();

        final ResultSet closedRs = st.executeQuery("SELECT 1");
        closedRs.close();
        sqlError("next() on closed ResultSet", new Body() {
            public void run() throws Exception { closedRs.next(); }
        });
        final ResultSet noRow = st.executeQuery("SELECT 1");
        sqlError("getInt before next()", new Body() {
            public void run() throws Exception { noRow.getInt(1); }
        });
        sqlError("unknown column label", new Body() {
            public void run() throws Exception { noRow.next(); noRow.getString("zzz"); }
        });
        sqlError("column index out of range", new Body() {
            public void run() throws Exception { noRow.getString(5); }
        });
        noRow.close();

        final Statement closedSt = con.createStatement();
        closedSt.close();
        sqlError("executeQuery on closed Statement", new Body() {
            public void run() throws Exception { closedSt.executeQuery("SELECT 1"); }
        });

        try {
            noRow.updateString(1, "x");
            check("update on ResultSet is not supported", false);
        } catch (SQLFeatureNotSupportedException e) {
            check("update on ResultSet -> SQLFeatureNotSupportedException", true);
        } catch (SQLException e) {
            check("update on ResultSet -> SQLFeatureNotSupportedException (got other SQLException)", false);
        }
        try {
            con.prepareCall("{call x()}");
            check("prepareCall not supported", false);
        } catch (SQLFeatureNotSupportedException e) {
            check("prepareCall -> SQLFeatureNotSupportedException", true);
        }
        st.close();

        Connection tmp = DriverManager.getConnection(URL);
        tmp.close();
        check("closed connection isClosed()", tmp.isClosed());
        check("closed connection isValid false", !tmp.isValid(1));
        final Connection closedCon = tmp;
        sqlError("createStatement on closed connection", new Body() {
            public void run() throws Exception { closedCon.createStatement(); }
        });
        tmp.close(); // second close must be harmless
        check("double close is harmless", true);
    }

    // ------------------------------------------------------------------ 7. metadata

    static void testMetadata(Connection con) throws Exception {
        section("7. DatabaseMetaData");
        exec(con, "DROP TABLE IF EXISTS np_child");
        exec(con, "DROP TABLE IF EXISTS np_parent");
        exec(con, "DROP TABLE IF EXISTS np_enroll");
        exec(con, "DROP VIEW IF EXISTS np_view");
        exec(con, "CREATE TABLE np_parent (id INTEGER PRIMARY KEY, name TEXT NOT NULL)");
        exec(con, "CREATE TABLE np_child (id INTEGER PRIMARY KEY, parent_id INTEGER, note VARCHAR(30), FOREIGN KEY (parent_id) REFERENCES np_parent(id) ON DELETE CASCADE)");
        exec(con, "CREATE TABLE np_enroll (sid INTEGER, cid INTEGER, grade TEXT, PRIMARY KEY (sid, cid))");
        exec(con, "CREATE INDEX np_idx_name ON np_student (name)");
        exec(con, "CREATE UNIQUE INDEX np_idx_note ON np_child (note)");
        exec(con, "CREATE VIEW np_view AS SELECT name FROM np_student");

        DatabaseMetaData md = con.getMetaData();
        List<String> tables = column(md.getTables(null, null, "np_%", new String[]{"TABLE"}), "TABLE_NAME");
        check("getTables(TABLE) lists np_student", tables.contains("np_student"));
        check("getTables(TABLE) lists np_parent and np_child", tables.contains("np_parent") && tables.contains("np_child"));
        check("getTables(TABLE) excludes the view", !tables.contains("np_view"));
        List<String> views = column(md.getTables(null, null, "np_%", new String[]{"VIEW"}), "TABLE_NAME");
        eq("getTables(VIEW)", views, Arrays.asList("np_view"));
        List<String> everything = column(md.getTables(null, null, "%", null), "TABLE_NAME");
        check("getTables(all) works with null types", everything.contains("np_view") && everything.contains("np_parent"));
        eq("getTables with exact name", column(md.getTables(null, null, "np_parent", null), "TABLE_NAME"), Arrays.asList("np_parent"));
        eq("getTables with no match", column(md.getTables(null, null, "zzz_none", null), "TABLE_NAME").size(), 0);
        List<String> types = column(md.getTableTypes(), "TABLE_TYPE");
        check("getTableTypes", types.contains("TABLE") && types.contains("VIEW"));

        ResultSet cols = md.getColumns(null, null, "np_child", "%");
        List<String> colNames = new ArrayList<String>();
        List<String> colTypes = new ArrayList<String>();
        while (cols.next()) {
            colNames.add(cols.getString("COLUMN_NAME"));
            colTypes.add(cols.getString("TYPE_NAME"));
        }
        eq("getColumns names", colNames, Arrays.asList("id", "parent_id", "note"));
        eq("getColumns type names", colTypes, Arrays.asList("INTEGER", "INTEGER", "VARCHAR(30)"));
        cols = md.getColumns(null, null, "np_parent", "name");
        cols.next();
        eq("getColumns NOT NULL -> columnNoNulls", cols.getInt("NULLABLE"), DatabaseMetaData.columnNoNulls);
        eq("getColumns IS_NULLABLE", cols.getString("IS_NULLABLE"), "NO");
        eq("getColumns ORDINAL_POSITION", cols.getInt("ORDINAL_POSITION"), 2);
        eq("getColumns column pattern filters", column(md.getColumns(null, null, "np_child", "p%"), "COLUMN_NAME"), Arrays.asList("parent_id"));

        ResultSet pk = md.getPrimaryKeys(null, null, "np_enroll");
        List<String> pkCols = new ArrayList<String>();
        while (pk.next()) pkCols.add(pk.getString("COLUMN_NAME") + "#" + pk.getInt("KEY_SEQ"));
        eq("getPrimaryKeys composite (ordered)", pkCols, Arrays.asList("sid#1", "cid#2"));
        eq("getPrimaryKeys single", column(md.getPrimaryKeys(null, null, "np_parent"), "COLUMN_NAME"), Arrays.asList("id"));

        ResultSet fk = md.getImportedKeys(null, null, "np_child");
        check("getImportedKeys has a row", fk.next());
        eq("FK PKTABLE_NAME", fk.getString("PKTABLE_NAME"), "np_parent");
        eq("FK PKCOLUMN_NAME", fk.getString("PKCOLUMN_NAME"), "id");
        eq("FK FKCOLUMN_NAME", fk.getString("FKCOLUMN_NAME"), "parent_id");
        eq("FK DELETE_RULE cascade", fk.getInt("DELETE_RULE"), DatabaseMetaData.importedKeyCascade);

        ResultSet ix = md.getIndexInfo(null, null, "np_student", false, false);
        List<String> ixNames = column(ix, "INDEX_NAME");
        check("getIndexInfo lists np_idx_name", ixNames.contains("np_idx_name"));
        ix = md.getIndexInfo(null, null, "np_child", true, false);
        boolean sawUnique = false;
        while (ix.next()) {
            if ("np_idx_note".equals(ix.getString("INDEX_NAME"))) sawUnique = !ix.getBoolean("NON_UNIQUE");
        }
        check("getIndexInfo unique index has NON_UNIQUE=false", sawUnique);
    }

    static List<String> column(ResultSet rs, String label) throws SQLException {
        List<String> out = new ArrayList<String>();
        while (rs.next()) out.add(rs.getString(label));
        rs.close();
        return out;
    }

    // ------------------------------------------------------------------ 8. transactions

    static void testTransactions(Connection con) throws Exception {
        section("8. Transactions and savepoints");
        exec(con, "DROP TABLE IF EXISTS np_tx");
        exec(con, "CREATE TABLE np_tx (id INTEGER PRIMARY KEY, v TEXT)");
        exec(con, "INSERT INTO np_tx VALUES (1, 'committed-before')");

        con.setAutoCommit(false);
        check("autoCommit false", !con.getAutoCommit());
        exec(con, "INSERT INTO np_tx VALUES (2, 'will-rollback')");
        eq("own uncommitted row visible", count(con, "np_tx"), 2L);
        con.rollback();
        eq("rollback removes it", count(con, "np_tx"), 1L);

        exec(con, "INSERT INTO np_tx VALUES (3, 'committed')");
        con.commit();
        eq("commit keeps it", count(con, "np_tx"), 2L);

        // a second connection must see only committed data
        exec(con, "INSERT INTO np_tx VALUES (4, 'uncommitted')");
        Connection reader = DriverManager.getConnection(URL);
        try {
            eq("[LOCK] second connection reads committed data only while a transaction is open", count(reader, "np_tx"), 2L);
        } catch (SQLException e) {
            check("[LOCK] second connection can read during open transaction (" + firstLine(e.getMessage()) + ")", false);
        }
        con.commit();
        eq("after commit second connection sees the row", count(reader, "np_tx"), 3L);
        reader.close();

        // savepoints
        exec(con, "INSERT INTO np_tx VALUES (10, 'before-sp')");
        Savepoint sp = con.setSavepoint("np_sp1");
        eq("savepoint name", sp.getSavepointName(), "np_sp1");
        exec(con, "INSERT INTO np_tx VALUES (11, 'after-sp')");
        exec(con, "INSERT INTO np_tx VALUES (12, 'after-sp-2')");
        eq("rows inside savepoint", count(con, "np_tx"), 6L);
        con.rollback(sp);
        eq("rollback to savepoint keeps earlier rows", count(con, "np_tx"), 4L);
        Savepoint sp2 = con.setSavepoint();
        exec(con, "INSERT INTO np_tx VALUES (13, 'x')");
        con.releaseSavepoint(sp2);
        con.commit();
        eq("release savepoint + commit", count(con, "np_tx"), 5L);

        // constraint failure inside a transaction: whole transaction can still be rolled back
        exec(con, "INSERT INTO np_tx VALUES (20, 'ok')");
        try {
            exec(con, "INSERT INTO np_tx VALUES (1, 'dup')");
            check("duplicate inside transaction throws", false);
        } catch (SQLException e) {
            check("duplicate inside transaction throws", true);
        }
        con.rollback();
        eq("rollback after failed statement", count(con, "np_tx"), 5L);

        // switching back to autocommit commits pending work
        exec(con, "INSERT INTO np_tx VALUES (30, 'pending')");
        con.setAutoCommit(true);
        check("autoCommit true again", con.getAutoCommit());
        Connection reader2 = DriverManager.getConnection(URL);
        eq("setAutoCommit(true) committed pending rows", count(reader2, "np_tx"), 6L);
        reader2.close();

        // closing with an open transaction rolls it back
        Connection c3 = DriverManager.getConnection(URL);
        c3.setAutoCommit(false);
        exec(c3, "INSERT INTO np_tx VALUES (40, 'lost')");
        c3.close();
        eq("close() with open transaction rolls back", count(con, "np_tx"), 6L);

        // batch inside manual transaction + rollback
        con.setAutoCommit(false);
        PreparedStatement ps = con.prepareStatement("INSERT INTO np_tx VALUES (?, 'b')");
        for (int i = 100; i < 110; i++) { ps.setInt(1, i); ps.addBatch(); }
        ps.executeBatch();
        ps.close();
        con.rollback();
        eq("batch inside transaction can be rolled back", count(con, "np_tx"), 6L);
        con.setAutoCommit(true);
    }

    // ------------------------------------------------------------------ 9. persistence, modes

    static void testPersistenceAndModes() throws Exception {
        section("9. Persistence, in-memory databases, nested paths, foreign keys");

        Connection a = DriverManager.getConnection(URL);
        long before = count(a, "np_student");
        a.close();
        Connection b = DriverManager.getConnection(URL);
        eq("data persists across connections", count(b, "np_student"), before);
        b.close();

        Connection m1 = DriverManager.getConnection("jdbc:sqlite::memory:");
        Connection m2 = DriverManager.getConnection("jdbc:sqlite::memory:");
        exec(m1, "CREATE TABLE mem (x INTEGER)");
        exec(m1, "INSERT INTO mem VALUES (1)");
        eq("memory db works", count(m1, "mem"), 1L);
        sqlError("memory databases are private per connection", new MemBody(m2));
        m1.close();
        m2.close();
        Connection m3 = DriverManager.getConnection("jdbc:sqlite:");
        exec(m3, "CREATE TABLE t (x)");
        check("empty path url = temporary database", true);
        m3.close();

        Connection nested = DriverManager.getConnection("jdbc:sqlite:np_sub/np_nested.db");
        exec(nested, "CREATE TABLE IF NOT EXISTS n (x INTEGER)");
        exec(nested, "INSERT INTO n VALUES (42)");
        check("nested folder is created automatically", count(nested, "n") >= 1);
        nested.close();

        // android_metadata must not be added to new files, DUAL must exist but never be stored
        String fresh = "np_sub/np_fresh_" + System.currentTimeMillis() + ".db";
        Connection fc = DriverManager.getConnection("jdbc:sqlite:" + fresh);
        exec(fc, "CREATE TABLE only_mine (x INTEGER)");
        Statement fs = fc.createStatement();
        ResultSet fr = fs.executeQuery("SELECT name FROM sqlite_master ORDER BY name");
        List<String> objects = new ArrayList<String>();
        while (fr.next()) objects.add(fr.getString(1));
        fr.close();
        eq("fresh database contains only my table (no android_metadata, no dual)", objects, Arrays.asList("only_mine"));
        fr = fs.executeQuery("SELECT dummy, 1 + 1 AS two FROM dual");
        check("SELECT ... FROM dual returns one row", fr.next());
        eq("dual.dummy is 'X'", fr.getString("dummy"), "X");
        eq("computed column from dual", fr.getInt("two"), 2);
        check("dual has exactly one row", !fr.next());
        fr.close();
        fr = fs.executeQuery("SELECT 'Hello' || ' ' || 'Oracle' AS greeting FROM DUAL");
        fr.next();
        eq("DUAL is case-insensitive", fr.getString(1), "Hello Oracle");
        fr.close();
        List<String> userTables = column(fc.getMetaData().getTables(null, null, "%", new String[]{"TABLE"}), "TABLE_NAME");
        check("getTables(TABLE) hides android_metadata and dual", !userTables.contains("android_metadata") && !userTables.contains("dual"));
        fs.close();
        fc.close();

        // foreign keys: SQLite default is OFF, ?foreign_keys=true turns them ON
        Connection plain = DriverManager.getConnection(URL);
        exec(plain, "DROP TABLE IF EXISTS np_fk_child");
        exec(plain, "DROP TABLE IF EXISTS np_fk_parent");
        exec(plain, "CREATE TABLE np_fk_parent (id INTEGER PRIMARY KEY)");
        exec(plain, "CREATE TABLE np_fk_child (id INTEGER PRIMARY KEY, pid INTEGER REFERENCES np_fk_parent(id))");
        Statement s = plain.createStatement();
        ResultSet r = s.executeQuery("PRAGMA foreign_keys");
        r.next();
        eq("default: foreign_keys = 0", r.getInt(1), 0);
        r.close();
        eq("default: orphan row allowed", s.executeUpdate("INSERT INTO np_fk_child VALUES (1, 999)"), 1);
        s.close();
        plain.close();

        final Connection strict = DriverManager.getConnection(URL + "?foreign_keys=true");
        Statement s2 = strict.createStatement();
        ResultSet r2 = s2.executeQuery("PRAGMA foreign_keys");
        r2.next();
        eq("?foreign_keys=true: foreign_keys = 1", r2.getInt(1), 1);
        r2.close();
        sqlError("?foreign_keys=true: orphan row rejected", new Body() {
            public void run() throws Exception { exec(strict, "INSERT INTO np_fk_child VALUES (2, 12345)"); }
        });
        s2.close();
        strict.close();
    }

    static class MemBody implements Body {
        final Connection c;
        MemBody(Connection c) { this.c = c; }
        public void run() throws Exception { count(c, "mem"); }
    }

    // ------------------------------------------------------------------ 10. concurrency

    static void testConcurrency() throws Exception {
        section("10. Concurrency (4 threads, own connection each, same file)");
        Connection setup = DriverManager.getConnection(URL);
        exec(setup, "DROP TABLE IF EXISTS np_conc");
        exec(setup, "CREATE TABLE np_conc (id INTEGER PRIMARY KEY AUTOINCREMENT, thread INTEGER, n INTEGER)");
        setup.close();

        final AtomicInteger ok = new AtomicInteger();
        final AtomicInteger busy = new AtomicInteger();
        final AtomicInteger crashes = new AtomicInteger();
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            final int id = t;
            threads[t] = new Thread(new Runnable() {
                public void run() {
                    Connection c = null;
                    try {
                        c = DriverManager.getConnection(URL);
                        PreparedStatement ps = c.prepareStatement("INSERT INTO np_conc (thread, n) VALUES (?, ?)");
                        for (int i = 0; i < 150; i++) {
                            try {
                                ps.setInt(1, id);
                                ps.setInt(2, i);
                                ps.executeUpdate();
                                ok.incrementAndGet();
                            } catch (SQLException e) {
                                busy.incrementAndGet();
                            }
                        }
                        ps.close();
                    } catch (Throwable e) {
                        crashes.incrementAndGet();
                    } finally {
                        try { if (c != null) c.close(); } catch (Throwable ignored) { }
                    }
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) t.join(60000);

        Connection verify = DriverManager.getConnection(URL);
        long rows = count(verify, "np_conc");
        verify.close();
        System.out.println("INFO  successful inserts=" + ok.get() + ", lock errors=" + busy.get() + ", crashes=" + crashes.get() + ", rows=" + rows);
        eq("no thread crashed", crashes.get(), 0);
        eq("row count equals successful inserts (no lost or phantom writes)", rows, (long) ok.get());
        check("most inserts succeeded (>= 90%)", ok.get() >= 540);
    }

    // ------------------------------------------------------------------ 11. large data

    static void testLargeData(Connection con) throws Exception {
        section("11. Large data and speed");
        exec(con, "DROP TABLE IF EXISTS np_big");
        exec(con, "CREATE TABLE np_big (id INTEGER PRIMARY KEY, grp INTEGER, payload TEXT)");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append((char) ('a' + (i % 26)));
        String payload = sb.toString();
        final int N = 30000;

        long t = System.currentTimeMillis();
        con.setAutoCommit(false);
        PreparedStatement ps = con.prepareStatement("INSERT INTO np_big (id, grp, payload) VALUES (?, ?, ?)");
        for (int i = 1; i <= N; i++) {
            ps.setInt(1, i);
            ps.setInt(2, i % 10);
            ps.setString(3, payload);
            ps.executeUpdate();
        }
        ps.close();
        con.commit();
        con.setAutoCommit(true);
        long insertMs = System.currentTimeMillis() - t;
        System.out.println("INFO  inserted " + N + " rows in " + insertMs + " ms");
        eq("rows inserted", count(con, "np_big"), (long) N);
        check("insert of 30000 rows finished in < 60 s", insertMs < 60000);

        t = System.currentTimeMillis();
        Statement st = con.createStatement();
        ResultSet rs = st.executeQuery("SELECT id, payload FROM np_big ORDER BY id");
        long rowsRead = 0, chars = 0, idSum = 0;
        while (rs.next()) {
            rowsRead++;
            idSum += rs.getInt(1);
            chars += rs.getString(2).length();
        }
        rs.close();
        long scanMs = System.currentTimeMillis() - t;
        System.out.println("INFO  scanned " + rowsRead + " rows (more than one 2 MB cursor window) in " + scanMs + " ms");
        eq("all rows read across cursor windows", rowsRead, (long) N);
        eq("sum of ids", idSum, (long) N * (N + 1) / 2);
        eq("total payload characters", chars, (long) N * 100);

        rs = st.executeQuery("SELECT grp, COUNT(*) FROM np_big GROUP BY grp ORDER BY grp");
        int groups = 0;
        boolean even = true;
        while (rs.next()) {
            groups++;
            if (rs.getInt(2) != N / 10) even = false;
        }
        rs.close();
        eq("GROUP BY groups", groups, 10);
        check("each group has 3000 rows", even);

        t = System.currentTimeMillis();
        exec(con, "CREATE INDEX IF NOT EXISTS np_big_grp ON np_big (grp)");
        rs = st.executeQuery("SELECT COUNT(*) FROM np_big WHERE grp = 3");
        rs.next();
        eq("indexed COUNT", rs.getInt(1), 3000);
        rs.close();
        eq("bulk UPDATE affected rows", st.executeUpdate("UPDATE np_big SET payload = 'x' WHERE grp = 3"), 3000);
        eq("bulk DELETE affected rows", st.executeUpdate("DELETE FROM np_big WHERE grp < 5"), 15000);
        eq("rows left", count(con, "np_big"), 15000L);
        System.out.println("INFO  index + bulk update/delete in " + (System.currentTimeMillis() - t) + " ms");
        st.close();
    }
}
