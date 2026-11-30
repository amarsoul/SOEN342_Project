package ats.persistence;

import static ats.persistence.SchemaFixture.count;
import static ats.persistence.SchemaFixture.exec;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// SchemaInstaller: detection of empty / installed / foreign databases, atomic install, and the
// statement splitter. File databases are created in a JUnit temporary folder only.
class SchemaInstallerTest {

    @TempDir
    Path tmp;

    private static String realScript() {
        return SchemaInstaller.loadResource(SchemaInstaller.SCHEMA_RESOURCE);
    }

    @Test
    void installsOnEmptyDatabaseThenRecognisesIt() throws SQLException {
        try (Database db = Database.openInMemory()) {
            assertEquals(SchemaInstaller.Result.INSTALLED, new SchemaInstaller(db).ensureSchema());
            assertEquals(SchemaInstaller.SCHEMA_VERSION, count(db, "PRAGMA user_version"));
            assertEquals(SchemaInstaller.Result.ALREADY_INSTALLED, new SchemaInstaller(db).ensureSchema());
            assertEquals(SchemaInstaller.Result.ALREADY_INSTALLED, new SchemaInstaller(db).ensureSchema());
            assertFalse(db.isInTransaction());
            assertTrue(db.connection().getAutoCommit());
        }
    }

    @Test
    void dataSurvivesReopeningTheFile() throws SQLException {
        Path file = tmp.resolve("data").resolve("ats.db");   // the folder is created by openFile
        try (Database db = Database.openFile(file)) {
            assertEquals(SchemaInstaller.Result.INSTALLED, new SchemaInstaller(db).ensureSchema());
            SchemaFixture.seed(db);
        }
        assertTrue(Files.exists(file));
        try (Database db = Database.openFile(file)) {
            assertEquals(SchemaInstaller.Result.ALREADY_INSTALLED, new SchemaInstaller(db).ensureSchema());
            assertEquals(2, count(db, "SELECT COUNT(*) FROM patients"));
            assertEquals(3, count(db, "SELECT COUNT(*) FROM service_types"));
            assertEquals(1, count(db, "PRAGMA foreign_keys"));
        }
    }

    @Test
    void partialSchemaIsReportedAndLeftUnchanged() throws SQLException {
        try (Database db = Database.openInMemory()) {
            List<String> statements = SchemaInstaller.splitStatements(realScript());
            // first statement is the PRAGMA, then clinic_locations and medical_specialties
            exec(db, statements.get(1));
            exec(db, statements.get(2));
            exec(db, "INSERT INTO clinic_locations(name) VALUES ('Main Clinic')");

            PersistenceException e = assertThrows(PersistenceException.class, () -> new SchemaInstaller(db).ensureSchema());
            assertTrue(e.getMessage().contains("missing"), e.getMessage());
            assertTrue(e.getMessage().contains("was not modified"), e.getMessage());
            assertEquals(2, count(db, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table'"));
            assertEquals(1, count(db, "SELECT COUNT(*) FROM clinic_locations"));
            assertEquals(0, count(db, "PRAGMA user_version"));
        }
    }

    @Test
    void foreignDatabaseIsNotTouched() throws SQLException {
        try (Database db = Database.openInMemory()) {
            exec(db, "CREATE TABLE notes (id INTEGER PRIMARY KEY, text TEXT)");
            exec(db, "INSERT INTO notes(text) VALUES ('keep me')");
            assertThrows(PersistenceException.class, () -> new SchemaInstaller(db).ensureSchema());
            assertEquals(1, count(db, "SELECT COUNT(*) FROM sqlite_master"));
            assertEquals(1, count(db, "SELECT COUNT(*) FROM notes"));
        }
    }

    @Test
    void differentDefinitionIsReported() throws SQLException {
        try (Database db = Database.openInMemory()) {
            String changed = realScript().replace("    phone       TEXT\n);", "    phone       TEXT,\n    email TEXT\n);");
            assertTrue(!changed.equals(realScript()), "test setup: the clinic_locations definition was not changed");
            new SchemaInstaller(db, changed, "changed.sql").ensureSchema();

            PersistenceException e = assertThrows(PersistenceException.class, () -> new SchemaInstaller(db).ensureSchema());
            assertTrue(e.getMessage().contains("clinic_locations has a different definition"), e.getMessage());
        }
    }

    @Test
    void unknownSchemaVersionIsReported() throws SQLException {
        try (Database db = Database.openInMemory()) {
            new SchemaInstaller(db).ensureSchema();
            exec(db, "PRAGMA user_version = 7");
            PersistenceException e = assertThrows(PersistenceException.class, () -> new SchemaInstaller(db).ensureSchema());
            assertTrue(e.getMessage().contains("user_version is 7"), e.getMessage());
        }
        try (Database db = Database.openInMemory()) {     // empty but marked with a version
            exec(db, "PRAGMA user_version = 3");
            assertThrows(PersistenceException.class, () -> new SchemaInstaller(db).ensureSchema());
            assertEquals(0, count(db, "SELECT COUNT(*) FROM sqlite_master"));
        }
    }

    @Test
    void failingStatementInstallsNothing() throws SQLException {
        try (Database db = Database.openInMemory()) {
            List<String> statements = SchemaInstaller.splitStatements(realScript());
            StringBuilder script = new StringBuilder();
            for (int i = 0; i < statements.size(); i++) {
                script.append(statements.get(i)).append('\n');
                if (i == 20) {
                    script.append("CREATE TABLE zz_broken (id INTEGER REFERENCES);\n");   // syntax error
                }
            }
            PersistenceException e = assertThrows(PersistenceException.class,
                    () -> new SchemaInstaller(db, script.toString(), "broken.sql").ensureSchema());
            assertTrue(e.getMessage().contains("nothing was installed"), e.getMessage());
            assertTrue(e.getCause() instanceof SQLException);
            assertEquals(0, count(db, "SELECT COUNT(*) FROM sqlite_master"));
            assertEquals(0, count(db, "PRAGMA user_version"));
            assertFalse(db.isInTransaction());

            // the same database can still be installed with the real script afterwards
            assertEquals(SchemaInstaller.Result.INSTALLED, new SchemaInstaller(db).ensureSchema());
        }
    }

    @Test
    void incompleteInstallIsNotReportedAsSuccess() throws SQLException {
        try (Database db = Database.openInMemory()) {
            // every statement succeeds, but the result is not the schema the script defines
            String script = "CREATE TABLE a (id INTEGER PRIMARY KEY);\nCREATE TABLE b (id INTEGER PRIMARY KEY);\nDROP TABLE b;\n";
            PersistenceException e = assertThrows(PersistenceException.class,
                    () -> new SchemaInstaller(db, script, "incomplete.sql").ensureSchema());
            assertTrue(e.getMessage().contains("could not be verified"), e.getMessage());
            assertEquals(0, count(db, "SELECT COUNT(*) FROM sqlite_master"));
            assertEquals(0, count(db, "PRAGMA user_version"));
        }
    }

    @Test
    void missingResourceFailsClearly() {
        PersistenceException e = assertThrows(PersistenceException.class,
                () -> SchemaInstaller.loadResource("/no-such-schema.sql"));
        assertTrue(e.getMessage().contains("not found on the classpath"), e.getMessage());
    }

    // ------------------------------------------------------------------ statement splitter

    @Test
    void schemaScriptSplitsIntoFiftyTwoStatements() {
        List<String> statements = SchemaInstaller.splitStatements(realScript());
        // PRAGMA foreign_keys + 23 tables + 11 triggers + 17 indexes
        assertEquals(1 + 23 + 11 + 17, statements.size());
        assertTrue(statements.get(0).startsWith("PRAGMA foreign_keys"));
        long triggers = statements.stream().filter(s -> s.startsWith("CREATE TRIGGER")).count();
        assertEquals(11, triggers);
        for (String s : statements) {
            assertTrue(s.endsWith(";"), "statement does not end with ';': " + s);
            if (s.startsWith("CREATE TRIGGER")) {
                assertTrue(s.endsWith("END;"), "trigger split inside its body: " + s);
            }
        }
    }

    @Test
    void splitterHandlesTriggersQuotesAndComments() {
        String script = String.join("\n",
                "-- a comment; with a semicolon",
                "CREATE TABLE t (id INTEGER, note TEXT DEFAULT 'a;b', \"odd;name\" TEXT); /* block; comment */",
                "INSERT INTO t(note) VALUES ('it''s; fine');",
                "CREATE TRIGGER tr AFTER INSERT ON t",
                "WHEN (CASE WHEN NEW.id > 0 THEN 1 ELSE 0 END) = 1",
                "BEGIN",
                "    UPDATE t SET note = 'end;' WHERE id = NEW.id;",
                "    SELECT CASE NEW.id WHEN 1 THEN RAISE(ABORT, 'one; END') END;",
                "END;",
                "CREATE INDEX ix ON t (id)",
                "");
        List<String> statements = SchemaInstaller.splitStatements(script);
        assertEquals(4, statements.size(), statements.toString());
        assertTrue(statements.get(0).contains("'a;b'") && statements.get(0).contains("\"odd;name\""));
        assertEquals("INSERT INTO t(note) VALUES ('it''s; fine');", statements.get(1));
        assertTrue(statements.get(2).startsWith("CREATE TRIGGER tr") && statements.get(2).endsWith("END;"));
        assertEquals("CREATE INDEX ix ON t (id)", statements.get(3));   // last statement without ';'
    }

    @Test
    void splitterRejectsUnterminatedText() {
        assertThrows(PersistenceException.class, () -> SchemaInstaller.splitStatements("SELECT 'oops;"));
        assertThrows(PersistenceException.class, () -> SchemaInstaller.splitStatements("SELECT 1; /* never closed"));
        assertThrows(PersistenceException.class,
                () -> SchemaInstaller.splitStatements("CREATE TRIGGER tr AFTER INSERT ON t BEGIN SELECT 1;"));
    }

    @Test
    void splitStatementsRunOnTheRealDriver() throws SQLException {
        // the splitter's output for the tricky script is accepted by SQLite as-is
        try (Database db = Database.openInMemory()) {
            db.runInTransaction(c -> {
                for (String s : SchemaInstaller.splitStatements(
                        "CREATE TABLE t (id INTEGER, note TEXT DEFAULT 'a;b');"
                                + "CREATE TRIGGER tr AFTER INSERT ON t BEGIN UPDATE t SET note = 'x;y' WHERE id = NEW.id; END;"
                                + "INSERT INTO t(id) VALUES (1);")) {
                    try (var st = c.createStatement()) {
                        st.execute(s);
                    }
                }
            });
            assertEquals("x;y", SchemaFixture.queryString(db, "SELECT note FROM t WHERE id = 1"));
        }
    }
}
