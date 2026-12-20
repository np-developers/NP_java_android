package com.example.npjava;

import java.util.ArrayList;
import java.util.List;

/** Small, dependency free helpers for working with SQLite SQL text. */
public final class SqlUtil {

    private SqlUtil() {}

    /** "name" with embedded quotes doubled. */
    public static String quoteId(String id) {
        return "\"" + id.replace("\"", "\"\"") + "\"";
    }

    /** 'text' with embedded quotes doubled. */
    public static String quoteLit(String s) {
        return "'" + s.replace("'", "''") + "'";
    }

    /**
     * Splits a script into single statements on ';'.
     * Understands '..' ".." `..` [..] quoting, -- and /* *\/ comments and
     * CREATE TRIGGER ... BEGIN ... END bodies (which contain ';').
     */
    public static List<String> split(String script) {
        List<String> out = new ArrayList<>();
        if (script == null) return out;
        int n = script.length();
        StringBuilder cur = new StringBuilder();
        boolean inTrigger = false;
        int depth = 0;
        int i = 0;
        boolean hasContent = false;
        StringBuilder firstWords = new StringBuilder();
        int wordsSeen = 0;

        while (i < n) {
            char c = script.charAt(i);

            if (c == '\'' || c == '"' || c == '`') {
                int j = i + 1;
                while (j < n) {
                    if (script.charAt(j) == c) {
                        if (j + 1 < n && script.charAt(j + 1) == c) { j += 2; continue; }
                        break;
                    }
                    j++;
                }
                j = Math.min(j + 1, n);
                cur.append(script, i, j);
                hasContent = true;
                i = j;
                continue;
            }
            if (c == '[') {
                int j = script.indexOf(']', i);
                j = j < 0 ? n : j + 1;
                cur.append(script, i, j);
                hasContent = true;
                i = j;
                continue;
            }
            if (c == '-' && i + 1 < n && script.charAt(i + 1) == '-') {
                int j = script.indexOf('\n', i);
                j = j < 0 ? n : j;
                cur.append(script, i, j);
                i = j;
                continue;
            }
            if (c == '/' && i + 1 < n && script.charAt(i + 1) == '*') {
                int j = script.indexOf("*/", i + 2);
                j = j < 0 ? n : j + 2;
                cur.append(script, i, j);
                i = j;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(script.charAt(j)) || script.charAt(j) == '_')) j++;
                String word = script.substring(i, j).toUpperCase();
                if (wordsSeen < 3) {
                    firstWords.append(word).append(' ');
                    wordsSeen++;
                    if (wordsSeen == 3) {
                        String fw = firstWords.toString();
                        inTrigger = fw.startsWith("CREATE TRIGGER") || fw.startsWith("CREATE TEMP TRIGGER")
                                || fw.startsWith("CREATE TEMPORARY TRIGGER");
                    }
                }
                if (inTrigger) {
                    if (word.equals("BEGIN") || word.equals("CASE")) depth++;
                    else if (word.equals("END") && depth > 0) depth--;
                }
                cur.append(script, i, j);
                hasContent = true;
                i = j;
                continue;
            }
            if (c == ';') {
                if (inTrigger && depth > 0) {
                    cur.append(c);
                    i++;
                    continue;
                }
                addStatement(out, cur, hasContent);
                cur.setLength(0);
                hasContent = false;
                inTrigger = false;
                depth = 0;
                firstWords.setLength(0);
                wordsSeen = 0;
                i++;
                continue;
            }
            if (!Character.isWhitespace(c)) hasContent = true;
            cur.append(c);
            i++;
        }
        addStatement(out, cur, hasContent);
        return out;
    }

    private static void addStatement(List<String> out, StringBuilder cur, boolean hasContent) {
        if (!hasContent) return;
        String s = cur.toString().trim();
        if (s.isEmpty()) return;
        // A statement that is only comments is not worth executing.
        if (firstKeyword(s).isEmpty()) return;
        out.add(s);
    }

    /** First SQL keyword in upper case (comments, whitespace and '(' skipped). */
    public static String firstKeyword(String sql) {
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c) || c == '(') { i++; continue; }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int j = sql.indexOf('\n', i);
                if (j < 0) return "";
                i = j + 1;
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int j = sql.indexOf("*/", i + 2);
                if (j < 0) return "";
                i = j + 2;
                continue;
            }
            break;
        }
        int j = i;
        while (j < n && Character.isLetter(sql.charAt(j))) j++;
        return sql.substring(i, j).toUpperCase();
    }

    /** True when the word RETURNING appears outside quotes/comments. */
    public static boolean hasReturning(String sql) {
        int n = sql.length();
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
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int j = sql.indexOf('\n', i);
                i = j < 0 ? n : j;
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int j = sql.indexOf("*/", i + 2);
                i = j < 0 ? n : j + 2;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_')) j++;
                if (sql.substring(i, j).equalsIgnoreCase("RETURNING")) return true;
                i = j;
                continue;
            }
            i++;
        }
        return false;
    }

    /** True for INSERT / UPDATE / DELETE / REPLACE (rows-affected statements). */
    public static boolean isDml(String sql) {
        String kw = firstKeyword(sql);
        return kw.equals("INSERT") || kw.equals("UPDATE") || kw.equals("DELETE") || kw.equals("REPLACE");
    }

    /** True when executing the statement produces a result set. */
    public static boolean returnsRows(String sql) {
        String kw = firstKeyword(sql);
        switch (kw) {
            case "SELECT":
            case "WITH":
            case "VALUES":
            case "EXPLAIN":
            case "PRAGMA":
                return true;
            case "INSERT":
            case "UPDATE":
            case "DELETE":
            case "REPLACE":
                return hasReturning(sql);
            default:
                return false;
        }
    }

    /** SQLite type affinity for a declared column type (see sqlite.org/datatype3.html). */
    public static String affinity(String declaredType) {
        String t = declaredType == null ? "" : declaredType.toUpperCase();
        if (t.contains("INT")) return "INTEGER";
        if (t.contains("CHAR") || t.contains("CLOB") || t.contains("TEXT")) return "TEXT";
        if (t.isEmpty() || t.contains("BLOB")) return "BLOB";
        if (t.contains("REAL") || t.contains("FLOA") || t.contains("DOUB")) return "REAL";
        return "NUMERIC";
    }

    /** Converts text typed by the user to the Java value best matching the column affinity. */
    public static Object coerce(String text, String declaredType) {
        if (text == null) return null;
        String aff = affinity(declaredType);
        String t = text.trim();
        try {
            switch (aff) {
                case "INTEGER":
                    return Long.parseLong(t);
                case "REAL":
                    return Double.parseDouble(t);
                case "NUMERIC":
                    try {
                        return Long.parseLong(t);
                    } catch (NumberFormatException e) {
                        return Double.parseDouble(t);
                    }
                default:
                    return text;
            }
        } catch (NumberFormatException e) {
            return text;
        }
    }

    // ------------------------------------------------------------------ CREATE TABLE text helpers

    /** If a quote / bracket / comment starts at i, returns the index just after it, otherwise i. */
    private static int skipToken(String s, int i) {
        int n = s.length();
        char c = s.charAt(i);
        if (c == '\'' || c == '"' || c == '`') {
            int j = i + 1;
            while (j < n) {
                if (s.charAt(j) == c) {
                    if (j + 1 < n && s.charAt(j + 1) == c) { j += 2; continue; }
                    break;
                }
                j++;
            }
            return Math.min(j + 1, n);
        }
        if (c == '[') {
            int j = s.indexOf(']', i);
            return j < 0 ? n : j + 1;
        }
        if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
            int j = s.indexOf('\n', i);
            return j < 0 ? n : j;
        }
        if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
            int j = s.indexOf("*/", i + 2);
            return j < 0 ? n : j + 2;
        }
        return i;
    }

    private static int findOpenParen(String s) {
        int i = 0;
        while (i < s.length()) {
            int k = skipToken(s, i);
            if (k != i) { i = k; continue; }
            if (s.charAt(i) == '(') return i;
            i++;
        }
        return -1;
    }

    /** Index of the ')' that closes the '(' at open, or -1. */
    private static int matchParen(String s, int open) {
        int depth = 0;
        int i = open;
        while (i < s.length()) {
            int k = skipToken(s, i);
            if (k != i) { i = k; continue; }
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
            i++;
        }
        return -1;
    }

    /** Expressions of every CHECK (...) constraint (column or table level) in a CREATE TABLE statement. */
    public static List<String> extractChecks(String createSql) {
        List<String> out = new ArrayList<>();
        if (createSql == null) return out;
        int open = findOpenParen(createSql);
        if (open < 0) return out;
        int i = open + 1;
        int n = createSql.length();
        while (i < n) {
            int k = skipToken(createSql, i);
            if (k != i) { i = k; continue; }
            char c = createSql.charAt(i);
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(createSql.charAt(j)) || createSql.charAt(j) == '_')) j++;
                if (createSql.substring(i, j).equalsIgnoreCase("CHECK")) {
                    int p = j;
                    while (p < n && Character.isWhitespace(createSql.charAt(p))) p++;
                    if (p < n && createSql.charAt(p) == '(') {
                        int end = matchParen(createSql, p);
                        if (end > p) {
                            out.add(createSql.substring(p + 1, end).trim());
                            i = end + 1;
                            continue;
                        }
                    }
                }
                i = j;
                continue;
            }
            i++;
        }
        return out;
    }

    /** What follows the column list of a CREATE TABLE, e.g. "WITHOUT ROWID" or "STRICT". */
    public static String tableTail(String createSql) {
        if (createSql == null) return "";
        int open = findOpenParen(createSql);
        if (open < 0) return "";
        int end = matchParen(createSql, open);
        return end < 0 ? "" : createSql.substring(end + 1).trim();
    }

    /** True when the word occurs outside quotes and comments. */
    public static boolean containsWord(String sql, String word) {
        int n = sql.length();
        int i = 0;
        while (i < n) {
            int k = skipToken(sql, i);
            if (k != i) { i = k; continue; }
            char c = sql.charAt(i);
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_')) j++;
                if (sql.substring(i, j).equalsIgnoreCase(word)) return true;
                i = j;
                continue;
            }
            i++;
        }
        return false;
    }

    /** COLLATE of every column that declares one (lower-case column name -> collation), read from the CREATE TABLE text. */
    public static java.util.Map<String, String> columnCollations(String createSql) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        if (createSql == null) return out;
        int open = findOpenParen(createSql);
        if (open < 0) return out;
        int close = matchParen(createSql, open);
        if (close < 0) return out;

        List<String> items = new ArrayList<>();
        int depth = 0;
        int start = open + 1;
        int i = open + 1;
        while (i < close) {
            int k = skipToken(createSql, i);
            if (k != i) { i = k; continue; }
            char c = createSql.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) {
                items.add(createSql.substring(start, i));
                start = i + 1;
            }
            i++;
        }
        items.add(createSql.substring(start, close));

        for (String raw : items) {
            String item = raw.trim();
            if (item.isEmpty()) continue;
            String name = firstName(item);
            if (name == null) continue;
            String upper = name.toUpperCase();
            boolean quoted = item.charAt(0) == '"' || item.charAt(0) == '`' || item.charAt(0) == '[';
            if (!quoted && (upper.equals("CONSTRAINT") || upper.equals("PRIMARY") || upper.equals("UNIQUE")
                    || upper.equals("CHECK") || upper.equals("FOREIGN"))) continue;
            String collation = collationOf(item);
            if (collation != null) out.put(name.toLowerCase(), collation);
        }
        return out;
    }

    private static String unquote(String tok) {
        if (tok.length() >= 2) {
            char f = tok.charAt(0);
            char l = tok.charAt(tok.length() - 1);
            if ((f == '"' && l == '"') || (f == '`' && l == '`') || (f == '\'' && l == '\'')) {
                return tok.substring(1, tok.length() - 1).replace("" + f + f, "" + f);
            }
            if (f == '[' && l == ']') return tok.substring(1, tok.length() - 1);
        }
        return tok;
    }

    /** Name at the start of a column definition (quoted or bare). */
    private static String firstName(String item) {
        int k = skipToken(item, 0);
        if (k != 0) return unquote(item.substring(0, k));
        int j = 0;
        while (j < item.length() && !Character.isWhitespace(item.charAt(j))) j++;
        return item.substring(0, j);
    }

    private static String collationOf(String item) {
        int n = item.length();
        int i = 0;
        while (i < n) {
            int k = skipToken(item, i);
            if (k != i) { i = k; continue; }
            char c = item.charAt(i);
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(item.charAt(j)) || item.charAt(j) == '_')) j++;
                if (item.substring(i, j).equalsIgnoreCase("COLLATE")) {
                    int p = j;
                    while (p < n && Character.isWhitespace(item.charAt(p))) p++;
                    int q = skipToken(item, p);
                    if (p < n && q != p) return unquote(item.substring(p, q));
                    int e = p;
                    while (e < n && (Character.isLetterOrDigit(item.charAt(e)) || item.charAt(e) == '_')) e++;
                    return e > p ? item.substring(p, e) : null;
                }
                i = j;
                continue;
            }
            i++;
        }
        return null;
    }
}
