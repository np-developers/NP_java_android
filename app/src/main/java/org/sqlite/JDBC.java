package org.sqlite;

import com.example.npjava.jdbc.SqliteJdbcDriver;

/**
 * Same class name as the well known sqlite-jdbc driver, so existing programs that do
 * Class.forName("org.sqlite.JDBC") work unchanged.
 */
public class JDBC extends SqliteJdbcDriver {
    static {
        SqliteJdbcDriver.register();
    }
}
