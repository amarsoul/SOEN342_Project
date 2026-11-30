package ats.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Installs the SQLite schema (resources/schema.sql) on an empty database, or checks that an
 * existing database already has exactly that schema.
 *
 *   empty database (no tables, triggers, indexes, user_version 0)  -> install everything
 *   every object of schema.sql present, same SQL, user_version 1   -> nothing to do
 *   anything else (some objects missing, different definitions,
 *   unknown user_version)                                           -> PersistenceException
 *
 * It never drops, alters or deletes anything, and there are no migrations: a database it
 * does not recognise is reported, not repaired. The whole install runs in ONE transaction
 * (SQLite DDL is transactional) and is verified before COMMIT, so a failed or incomplete
 * install leaves the database empty.
 */
public final class SchemaInstaller {

    /** Classpath location of the schema script (PoC/resources/schema.sql). */
    public static final String SCHEMA_RESOURCE = "/schema.sql";

    /** Stored in PRAGMA user_version once the schema is installed. */
    public static final int SCHEMA_VERSION = 1;

    public enum Result { INSTALLED, ALREADY_INSTALLED }

    private static final Pattern CREATE = Pattern.compile(
            "^create\\s+(?:unique\\s+)?(table|trigger|index|view)\\s+(?:if\\s+not\\s+exists\\s+)?([a-z_][a-z0-9_]*)");

    private final Database db;
    private final String sourceName;
    private final List<String> statements;
    private final Map<String, SchemaObject> expected;   // name -> object defined by the script


    public SchemaInstaller(Database db) {
        this(db, loadResource(SCHEMA_RESOURCE), SCHEMA_RESOURCE);
    }

    // package-private: lets the tests install a different (for example broken) script
    SchemaInstaller(Database db, String scriptText, String sourceName) {
        this.db = db;
        this.sourceName = sourceName;
        this.statements = splitStatements(scriptText);
        this.expected = new LinkedHashMap<>();
        for (String sql : statements) {
            SchemaObject o = SchemaObject.parse(sql);
            if (o != null) {
                if (expected.put(o.name, o) != null) {
                    throw new PersistenceException(sourceName + " defines " + o.name + " twice");
                }
            }
        }
        if (expected.isEmpty()) {
            throw new PersistenceException(sourceName + " does not create any table");
        }
    }

    /** Number of tables, triggers and indexes the script creates (used by the tests). */
    public int expectedCount(String type) {
        int n = 0;
        for (SchemaObject o : expected.values()) {
            if (o.type.equals(type)) {
                n++;
            }
        }
        return n;
    }

    /** Installs the schema on an empty database, or checks that it is already installed. */
    public Result ensureSchema() {
        State state = db.inTransaction(c -> readState(c));   // BEGIN IMMEDIATE: nobody changes it meanwhile

        if (state.isEmpty()) {
            install();
            return Result.INSTALLED;
        }
        List<String> problems = compare(state);
        if (!problems.isEmpty()) {
            throw new PersistenceException("the database does not have the expected schema ("
                    + sourceName + ", version " + SCHEMA_VERSION + "); it was not modified. Problems: "
                    + String.join("; ", problems));
        }
        return Result.ALREADY_INSTALLED;
    }

    private void install() {
        db.runInTransaction(c -> {
            State now = readState(c);
            if (!now.isEmpty()) {   // something was created between the check and the install
                throw new PersistenceException("the database is no longer empty; schema not installed");
            }
            try (Statement s = c.createStatement()) {
                for (String sql : statements) {
                    try {
                        s.execute(sql);
                    } catch (SQLException e) {
                        throw new PersistenceException("schema installation failed, nothing was installed. Statement: "
                                + firstLine(sql) + " -> " + Database.describe(e), e);
                    }
                }
                s.execute("PRAGMA user_version = " + SCHEMA_VERSION);
            }
            // verify before COMMIT: an incomplete install is rolled back, never reported as a success
            List<String> problems = compare(readState(c));
            if (!problems.isEmpty()) {
                throw new PersistenceException("schema installation could not be verified, nothing was installed: "
                        + String.join("; ", problems));
            }
        });
    }


    // ------------------------------------------------------------------ checking

    private static final class State {
        final int userVersion;
        final Map<String, SchemaObject> objects = new LinkedHashMap<>();

        State(int userVersion) {
            this.userVersion = userVersion;
        }

        boolean isEmpty() {
            return userVersion == 0 && objects.isEmpty();
        }
    }

    private static State readState(Connection c) throws SQLException {
        State state;
        try (Statement s = c.createStatement()) {
            try (ResultSet r = s.executeQuery("PRAGMA user_version")) {
                state = new State(r.next() ? r.getInt(1) : 0);
            }
            // sqlite_% objects belong to SQLite itself (autoindexes, sqlite_sequence...)
            try (ResultSet r = s.executeQuery(
                    "SELECT type, name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite\\_%' ESCAPE '\\'")) {
                while (r.next()) {
                    String name = r.getString(2).toLowerCase(Locale.ROOT);
                    state.objects.put(name, new SchemaObject(r.getString(1), name, r.getString(3)));
                }
            }
        }
        return state;
    }

    // differences between the database and the script; empty = the schema is installed.
    // Objects that the script does not define are tolerated (they do not change ours).
    private List<String> compare(State state) {
        List<String> problems = new ArrayList<>();
        if (state.userVersion != SCHEMA_VERSION) {
            problems.add("user_version is " + state.userVersion + ", expected " + SCHEMA_VERSION);
        }
        List<String> missing = new ArrayList<>();
        for (SchemaObject want : expected.values()) {
            SchemaObject have = state.objects.get(want.name);
            if (have == null) {
                missing.add(want.type + " " + want.name);
            } else if (!have.type.equals(want.type) || !normalize(have.sql).equals(want.normalizedSql)) {
                problems.add(want.type + " " + want.name + " has a different definition");
            }
        }
        if (!missing.isEmpty()) {
            problems.add(missing.size() + " of " + expected.size() + " objects missing: "
                    + String.join(", ", missing.subList(0, Math.min(5, missing.size())))
                    + (missing.size() > 5 ? ", ..." : ""));
        }
        return problems;
    }

    private static final class SchemaObject {
        final String type;
        final String name;
        final String sql;
        final String normalizedSql;

        SchemaObject(String type, String name, String sql) {
            this.type = type;
            this.name = name;
            this.sql = sql;
            this.normalizedSql = normalize(sql);
        }

        // null if the statement does not create a table, trigger, index or view (e.g. PRAGMA)
        static SchemaObject parse(String sql) {
            Matcher m = CREATE.matcher(normalize(sql));
            if (!m.find()) {
                return null;
            }
            return new SchemaObject(m.group(1), m.group(2), sql);
        }
    }


    // ------------------------------------------------------------------ SQL text

    /**
     * Splits a SQL script into statements (each ending with its ';'). A ';' ends a statement
     * only outside quotes ('...', "...", `...`, [...]) and comments (-- and slash-star), and,
     * in a CREATE TRIGGER, only after the END that closes its BEGIN ... END body
     * (CASE ... END inside the trigger is counted separately). Statements that are only
     * comments or blank are dropped.
     */
    static List<String> splitStatements(String script) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        StringBuilder code = new StringBuilder();   // current statement without comments/strings, for keywords
        boolean trigger = false;
        boolean beginSeen = false;
        boolean bodyClosed = false;
        int caseDepth = 0;

        int n = script.length();
        int i = 0;
        while (i < n) {
            char ch = script.charAt(i);
            char next = i + 1 < n ? script.charAt(i + 1) : '\0';

            if (ch == '-' && next == '-') {                       // line comment
                int end = script.indexOf('\n', i);
                end = end < 0 ? n : end;
                current.append(script, i, end);
                code.append(' ');
                i = end;
                continue;
            }
            if (ch == '/' && next == '*') {                       // block comment
                int end = script.indexOf("*/", i + 2);
                if (end < 0) {
                    throw new PersistenceException("unterminated /* comment in the schema script");
                }
                current.append(script, i, end + 2);
                code.append(' ');
                i = end + 2;
                continue;
            }
            if (ch == '\'' || ch == '"' || ch == '`' || ch == '[') {  // quoted text or identifier
                char close = ch == '[' ? ']' : ch;
                int j = i + 1;
                while (true) {
                    if (j >= n) {
                        throw new PersistenceException("unterminated quote " + ch + " in the schema script");
                    }
                    if (script.charAt(j) == close) {
                        if (close != ']' && j + 1 < n && script.charAt(j + 1) == close) {
                            j += 2;                               // doubled quote = escaped quote
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                current.append(script, i, j + 1);
                code.append(" ? ");
                i = j + 1;
                continue;
            }
            if (Character.isLetter(ch) || ch == '_') {             // a word: maybe a keyword
                int j = i;
                while (j < n && (Character.isLetterOrDigit(script.charAt(j)) || script.charAt(j) == '_')) {
                    j++;
                }
                String word = script.substring(i, j).toUpperCase(Locale.ROOT);
                current.append(script, i, j);
                code.append(word).append(' ');
                if (!trigger && code.toString().trim().matches("CREATE\\s+((TEMP|TEMPORARY)\\s+)?TRIGGER")) {
                    trigger = true;
                }
                if (trigger) {
                    switch (word) {
                        case "CASE" -> caseDepth++;
                        case "BEGIN" -> beginSeen = true;
                        case "END" -> {
                            if (caseDepth > 0) {
                                caseDepth--;
                            } else if (beginSeen) {
                                bodyClosed = true;
                            }
                        }
                        default -> { }
                    }
                }
                i = j;
                continue;
            }

            current.append(ch);
            code.append(ch);
            i++;
            if (ch == ';' && (!trigger || bodyClosed)) {
                addStatement(result, current, code);
                current.setLength(0);
                code.setLength(0);
                trigger = false;
                beginSeen = false;
                bodyClosed = false;
                caseDepth = 0;
            }
        }
        if (trigger && !bodyClosed && !code.toString().isBlank()) {
            throw new PersistenceException("unterminated CREATE TRIGGER (missing END;) in the schema script");
        }
        addStatement(result, current, code);
        return result;
    }

    private static void addStatement(List<String> result, StringBuilder text, StringBuilder code) {
        String c = code.toString().replace(";", "").trim();
        if (!c.isEmpty()) {
            result.add(stripLeadingComments(text.toString()));
        }
    }

    // the comments in front of a statement belong to the script, not to the statement
    private static String stripLeadingComments(String s) {
        int i = 0;
        int n = s.length();
        while (i < n) {
            if (Character.isWhitespace(s.charAt(i))) {
                i++;
            } else if (s.startsWith("--", i)) {
                int end = s.indexOf('\n', i);
                i = end < 0 ? n : end + 1;
            } else if (s.startsWith("/*", i)) {
                int end = s.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else {
                break;
            }
        }
        return s.substring(i).trim();
    }

    /**
     * Canonical form used to compare a statement of the script with sqlite_master.sql:
     * comments removed, whitespace collapsed, keywords and names lower-cased (quoted text kept
     * as written), no trailing ';'.
     */
    static String normalize(String sql) {
        if (sql == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        int n = sql.length();
        int i = 0;
        boolean space = false;
        while (i < n) {
            char ch = sql.charAt(i);
            char next = i + 1 < n ? sql.charAt(i + 1) : '\0';
            if (ch == '-' && next == '-') {
                int end = sql.indexOf('\n', i);
                i = end < 0 ? n : end;
                space = true;
                continue;
            }
            if (ch == '/' && next == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                space = true;
                continue;
            }
            if (Character.isWhitespace(ch)) {
                space = true;
                i++;
                continue;
            }
            if (space && out.length() > 0) {
                out.append(' ');
            }
            space = false;
            if (ch == '\'' || ch == '"' || ch == '`' || ch == '[') {
                char close = ch == '[' ? ']' : ch;
                int j = i + 1;
                while (j < n) {
                    if (sql.charAt(j) == close) {
                        if (close != ']' && j + 1 < n && sql.charAt(j + 1) == close) {
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                int end = Math.min(j + 1, n);
                out.append(sql, i, end);
                i = end;
                continue;
            }
            out.append(Character.toLowerCase(ch));
            i++;
        }
        String s = out.toString().trim();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    private static String firstLine(String sql) {
        for (String line : sql.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty() && !t.startsWith("--")) {
                return t;
            }
        }
        return sql.trim();
    }

    static String loadResource(String path) {   // package-private for the tests
        try (InputStream in = SchemaInstaller.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new PersistenceException("the schema script " + path + " was not found on the classpath"
                        + " (build with Maven, or add PoC/resources to the classpath)");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new PersistenceException("cannot read the schema script " + path + ": " + e.getMessage(), e);
        }
    }
}
