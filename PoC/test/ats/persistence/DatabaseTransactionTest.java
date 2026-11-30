package ats.persistence;

import static ats.persistence.SchemaFixture.count;
import static ats.persistence.SchemaFixture.exec;
import static ats.persistence.SchemaFixture.queryInt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

// Transaction behaviour of Database (D-30) with the real Xerial driver, on a database file in a
// JUnit temporary folder so that a second connection can check what was really committed.
// Tests A-G follow the Task 2 specification.
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class DatabaseTransactionTest {

    @TempDir
    Path tmp;

    private Path file;
    private Database db;

    @BeforeEach
    void open() throws SQLException {
        file = tmp.resolve("tx.db");
        db = Database.openFile(file);
        exec(db, "CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT NOT NULL)");
    }

    @AfterEach
    void close() {
        db.close();
    }

    private static void insert(Connection c, String v) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO t(v) VALUES ('" + v + "')");
        }
    }

    // what another connection (a second program) sees: only committed data
    private int committedRows() throws SQLException {
        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            return queryInt(other, "SELECT COUNT(*) FROM t");
        }
    }

    private int committedRows(String v) throws SQLException {
        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            return queryInt(other, "SELECT COUNT(*) FROM t WHERE v = '" + v + "'");
        }
    }

    private void assertNoTransaction() throws SQLException {
        assertFalse(db.isInTransaction());
        assertTrue(db.connection().getAutoCommit(), "JDBC auto-commit must stay on");
        // a new transaction can start, so no BEGIN was left open
        db.runInTransaction(c -> insert(c, "probe"));
        exec(db, "DELETE FROM t WHERE v = 'probe'");
    }

    // ------------------------------------------------------------------ A. commit

    @Test
    @DisplayName("A. a successful transaction is committed and visible to another connection")
    void a_commit() throws SQLException {
        int result = db.inTransaction(c -> {
            insert(c, "x");
            insert(c, "y");
            assertTrue(db.isInTransaction());
            assertEquals(0, committedRows(), "uncommitted rows must not be visible to another connection");
            return 42;
        });
        assertEquals(42, result);
        assertEquals(2, committedRows());
        assertNoTransaction();
    }

    // ------------------------------------------------------------------ B. rollback

    @Test
    @DisplayName("B. a failure rolls everything back and the original exception is rethrown")
    void b_rollback() throws SQLException {
        IllegalStateException boom = new IllegalStateException("boom");
        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> db.runInTransaction(c -> {
            insert(c, "x");
            throw boom;
        }));
        assertSame(boom, thrown);
        assertEquals(0, thrown.getSuppressed().length, "the rollback itself must not fail");
        assertEquals(0, committedRows());
        assertNoTransaction();
    }

    @Test
    @DisplayName("B. an SQLException is wrapped once in a PersistenceException that keeps it as cause")
    void b_sqlExceptionWrapped() throws SQLException {
        PersistenceException e = assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> {
            insert(c, "x");
            exec(db, "INSERT INTO t(v) VALUES (NULL)");   // NOT NULL violation from SQLite
        }));
        assertTrue(e.getCause() instanceof SQLException);
        assertTrue(e.getMessage().contains("NOT NULL"), e.getMessage());
        assertEquals(0, committedRows());
        assertNoTransaction();
    }

    @Test
    @DisplayName("B. a PersistenceException thrown by the work is not wrapped again")
    void b_persistenceExceptionUnchanged() throws SQLException {
        PersistenceException original = new PersistenceException("domain rule failed");
        assertSame(original, assertThrows(PersistenceException.class,
                () -> db.runInTransaction(c -> { insert(c, "x"); throw original; })));
        assertEquals(0, committedRows());
    }

    @Test
    @DisplayName("B. an Error is rolled back and rethrown unchanged")
    void b_error() throws SQLException {
        AssertionError err = new AssertionError("fatal");
        assertSame(err, assertThrows(AssertionError.class,
                () -> db.runInTransaction(c -> { insert(c, "x"); throw err; })));
        assertEquals(0, committedRows());
        assertNoTransaction();
    }

    // ------------------------------------------------------------------ C. nested calls

    @Test
    @DisplayName("C. nested calls join the outer transaction: one BEGIN, one COMMIT")
    void c_nestedJoins() throws SQLException {
        db.runInTransaction(c -> {
            insert(c, "outer");
            db.runInTransaction(inner -> {
                assertSame(c, inner);
                insert(inner, "inner");   // a second BEGIN here would fail ("within a transaction")
                db.runInTransaction(deeper -> insert(deeper, "deeper"));
            });
            assertTrue(db.isInTransaction(), "the nested call must not end the outer transaction");
            assertEquals(0, committedRows(), "the nested call must not commit on its own");
        });
        assertEquals(3, committedRows());
        assertNoTransaction();
    }

    @Test
    @DisplayName("C. a nested failure rolls back the whole transaction even if the caller catches it")
    void c_nestedFailureCaught() throws SQLException {
        PersistenceException e = assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> {
            insert(c, "outer");
            try {
                db.runInTransaction(inner -> {
                    insert(inner, "inner");
                    throw new IllegalArgumentException("nested failure");
                });
                fail("the nested failure must propagate to its caller");
            } catch (IllegalArgumentException expected) {
                // the caller ignores it ...
            }
            insert(c, "after");
        }));
        assertTrue(e.getMessage().contains("nested operation failed"), e.getMessage());
        assertEquals(0, committedRows(), "... but nothing may be committed");
        assertNoTransaction();   // depth and rollback-only flag were reset
    }

    @Test
    @DisplayName("C. a nested failure that is not caught rolls back and keeps the original exception")
    void c_nestedFailurePropagates() throws SQLException {
        IllegalArgumentException original = new IllegalArgumentException("nested");
        assertSame(original, assertThrows(IllegalArgumentException.class, () -> db.runInTransaction(c -> {
            insert(c, "outer");
            db.runInTransaction(inner -> { throw original; });
        })));
        assertEquals(0, committedRows());
        assertNoTransaction();
    }

    // ------------------------------------------------------------------ D. savepoints

    @Test
    @DisplayName("D. a failed savepoint undoes only its own work; the transaction still commits")
    void d_savepoint() throws SQLException {
        db.runInTransaction(c -> {
            insert(c, "A");
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> db.runInSavepoint("row_b", sp -> {
                        insert(sp, "B");
                        throw new IllegalStateException("bad row");
                    }));
            assertEquals("bad row", e.getMessage());
            assertEquals(0, e.getSuppressed().length);
            db.runInSavepoint("row_c", sp -> insert(sp, "C"));
        });
        assertEquals(1, committedRows("A"));
        assertEquals(0, committedRows("B"));
        assertEquals(1, committedRows("C"));
        assertNoTransaction();
    }

    @Test
    @DisplayName("D. savepoint with a real schema trigger: the rejected CSV row is skipped, the others are kept")
    void d_savepointWithSchemaTrigger() throws SQLException {
        try (Database clinic = SchemaFixture.installedInMemory()) {
            SchemaFixture.seed(clinic);
            String[][] rows = {{"09:00", "09:30"}, {"09:15", "09:45"}, {"09:30", "10:00"}};   // row 2 overlaps row 1
            List<String> rejected = new ArrayList<>();
            clinic.runInTransaction(c -> {
                for (int i = 0; i < rows.length; i++) {
                    int id = i + 1;
                    String[] row = rows[i];
                    try {
                        clinic.runInSavepoint("csv_row", sp -> SchemaFixture.slot(clinic, id, 1, "2026-12-10", row[0], row[1]));
                    } catch (PersistenceException e) {
                        rejected.add(id + ": " + e.getMessage());
                    }
                }
            });
            assertEquals(1, rejected.size(), rejected.toString());
            assertTrue(rejected.get(0).startsWith("2: ") && rejected.get(0).contains("overlaps"), rejected.toString());
            assertEquals(2, count(clinic, "SELECT COUNT(*) FROM time_slots"));
        }
    }

    @Test
    @DisplayName("D. a nested inTransaction failure inside an undone savepoint does not doom the transaction")
    void d_savepointContainsNestedFailure() throws SQLException {
        db.runInTransaction(c -> {
            insert(c, "A");
            assertThrows(IllegalStateException.class, () -> db.runInSavepoint("part", sp -> {
                insert(sp, "B");
                db.runInTransaction(inner -> { throw new IllegalStateException("nested"); });
            }));
        });
        assertEquals(1, committedRows("A"));
        assertEquals(0, committedRows("B"));
    }

    @Test
    @DisplayName("D. savepoint outside a transaction and unsafe names are refused")
    void d_savepointMisuse() throws SQLException {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> db.savepoint("sp", c -> 1));
        assertTrue(e.getMessage().contains("inside inTransaction"), e.getMessage());

        for (String bad : new String[]{null, "", "1abc", "sp; DROP TABLE t", "a-b", "x".repeat(65), "\"sp\""}) {
            db.runInTransaction(c -> assertThrows(IllegalArgumentException.class, () -> db.savepoint(bad, x -> 1),
                    "name should be refused: " + bad));
        }
        assertEquals(1, count(db, "SELECT COUNT(*) FROM sqlite_master WHERE name = 't'"));
        assertNoTransaction();
    }

    // ------------------------------------------------------------------ E. two connections

    @Test
    @DisplayName("E. a second writer gets a clear busy error, then succeeds after the first commits")
    void e_concurrentWriters() throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            // Database B lives in its own thread (a Database is confined to the thread that opened it)
            Database b = other.submit(() -> Database.openFile(file, 200)).get(10, TimeUnit.SECONDS);

            db.runInTransaction(c -> {
                insert(c, "from A");
                Future<PersistenceException> attempt = other.submit(() -> {
                    try {
                        b.runInTransaction(cb -> insert(cb, "from B"));
                        return null;
                    } catch (PersistenceException e) {
                        assertFalse(b.isInTransaction());
                        assertTrue(b.connection().getAutoCommit());
                        return e;
                    }
                });
                PersistenceException busy = get(attempt);
                assertNotNull(busy, "B must not get the write lock while A holds it");
                assertTrue(busy.getMessage().contains("busy"), busy.getMessage());
                assertTrue(busy.getCause() instanceof SQLException);
                assertEquals(5, ((SQLException) busy.getCause()).getErrorCode() & 0xff, "SQLITE_BUSY");
                assertEquals(0, busy.getSuppressed().length, "no rollback may be attempted for a BEGIN that failed");
            });

            // A committed: the same B connection can now write
            get(other.submit(() -> {
                b.runInTransaction(cb -> insert(cb, "from B"));
                b.close();
                return null;
            }));
            assertEquals(1, committedRows("from A"));
            assertEquals(1, committedRows("from B"));
        } finally {
            other.shutdownNow();
            assertTrue(other.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("E. COMMIT blocked by a reader: the transaction is rolled back and the database stays usable")
    void e_commitBusy() throws SQLException {
        db.close();
        db = Database.openFile(file, 200);
        try (Connection reader = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            PersistenceException e = assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> {
                insert(c, "blocked");
                // the reader takes a shared lock and keeps it: A cannot get the exclusive lock to commit
                try (Statement s = reader.createStatement()) {
                    s.execute("BEGIN");
                    queryInt(reader, "SELECT COUNT(*) FROM t");
                }
            }));
            assertTrue(e.getMessage().contains("busy"), e.getMessage());
            try (Statement s = reader.createStatement()) {
                s.execute("COMMIT");
            }
        }
        assertEquals(0, committedRows("blocked"));
        assertNoTransaction();
    }

    @Test
    @DisplayName("E. a Database refuses to be used from another thread")
    void e_threadConfinement() throws Exception {
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<Throwable> f = other.submit(() -> {
                try {
                    db.runInTransaction(c -> insert(c, "x"));
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            Throwable t = f.get(10, TimeUnit.SECONDS);
            assertTrue(t instanceof IllegalStateException, String.valueOf(t));
        } finally {
            other.shutdownNow();
        }
        assertEquals(0, committedRows());
    }

    private static <T> T get(Future<T> f) {
        try {
            return f.get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("background step failed or timed out", e);
        }
    }

    // ------------------------------------------------------------------ F. recovery

    @Test
    @DisplayName("F. after every kind of failure the connection is reusable and auto-commit is still on")
    void f_recovery() throws SQLException {
        for (int i = 0; i < 3; i++) {
            assertThrows(RuntimeException.class, () -> db.runInTransaction(c -> {
                insert(c, "x");
                throw new RuntimeException("failure");
            }));
            assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> exec(db, "INSERT INTO nope VALUES (1)")));
        }
        assertNoTransaction();
        db.runInTransaction(c -> insert(c, "ok"));
        assertEquals(1, committedRows());
    }

    @Test
    @DisplayName("F. work that ends the transaction behind Database's back does not leave it confused")
    void f_workEndsTransaction() throws SQLException {
        RuntimeException original = new RuntimeException("after manual commit");
        RuntimeException e = assertThrows(RuntimeException.class, () -> db.runInTransaction(c -> {
            insert(c, "x");
            exec(db, "COMMIT");   // misuse: the rollback that follows finds no transaction
            throw original;
        }));
        assertSame(original, e);
        assertEquals(0, e.getSuppressed().length);
        assertEquals(1, committedRows(), "the manual COMMIT already made the row permanent (mappers must not do this)");
        assertNoTransaction();
    }

    @Test
    @DisplayName("F. a connection in an unknown state is replaced by a fresh one")
    void f_reconnect() throws SQLException {
        db.runInTransaction(c -> insert(c, "kept"));
        IllegalStateException original = new IllegalStateException("connection lost");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> db.runInTransaction(c -> {
            insert(c, "lost");
            c.close();   // simulate a broken connection: ROLLBACK cannot run
            throw original;
        }));
        assertSame(original, e);
        assertTrue(e.getSuppressed().length >= 1, "the failed rollback is attached as suppressed");
        assertFalse(db.isClosed(), "a new connection was opened");
        assertEquals(1, count(db, "PRAGMA foreign_keys"), "the new connection has the PRAGMAs too");
        assertEquals(1, committedRows("kept"));
        assertEquals(0, committedRows("lost"));
        assertNoTransaction();
    }

    @Test
    @DisplayName("F. closing in the middle of a transaction discards it; using a closed Database fails clearly")
    void f_close() throws SQLException {
        db.close();
        db.close();   // idempotent
        PersistenceException e = assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> { }));
        assertTrue(e.getMessage().contains("closed"));
        db = Database.openFile(file);
        assertEquals(1, count(db, "PRAGMA foreign_keys"));
        assertEquals(5000, count(db, "PRAGMA busy_timeout"));
    }

    @Test
    @DisplayName("F. an in-memory database also has foreign keys on")
    void f_inMemory() throws SQLException {
        try (Database mem = Database.openInMemory()) {
            assertEquals(1, count(mem, "PRAGMA foreign_keys"));
            assertEquals(Database.DEFAULT_BUSY_TIMEOUT_MS, count(mem, "PRAGMA busy_timeout"));
        }
    }

    // ------------------------------------------------------------------ G. regression (D-30)

    @Test
    @DisplayName("G. the driver really rejects setAutoCommit(false) followed by BEGIN IMMEDIATE")
    void g_invalidCombinationFailsOnTheDriver() throws SQLException {
        // what Database must never do, shown on a separate raw connection
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + file)) {
            raw.setAutoCommit(false);
            SQLException e = assertThrows(SQLException.class, () -> {
                try (Statement s = raw.createStatement()) {
                    s.execute("BEGIN IMMEDIATE");
                }
            });
            assertTrue(e.getMessage().contains("within a transaction"), e.getMessage());
            raw.rollback();
            raw.setAutoCommit(true);
        }
    }

    @Test
    @DisplayName("G. auto-commit stays on before, during and after a Database transaction")
    void g_autoCommitAlwaysOn() throws SQLException {
        assertTrue(db.connection().getAutoCommit());
        db.runInTransaction(c -> {
            assertTrue(c.getAutoCommit());
            db.runInSavepoint("sp", sp -> assertTrue(sp.getAutoCommit()));
        });
        assertTrue(db.connection().getAutoCommit());
    }

    @Test
    @DisplayName("G. the persistence code never uses JDBC transaction methods")
    void g_sourceScan() throws IOException {
        Path dir = Paths.get("src", "ats", "persistence");   // Maven runs the tests from PoC/
        assertTrue(Files.isDirectory(dir), "run the tests from the PoC folder (mvn test): " + dir.toAbsolutePath());
        Pattern forbidden = Pattern.compile("\\.\\s*(setAutoCommit|commit|rollback|setSavepoint|releaseSavepoint)\\s*\\(");
        List<String> hits = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String code = withoutCommentsAndStrings(Files.readString(f, StandardCharsets.UTF_8));
                Matcher m = forbidden.matcher(code);
                while (m.find()) {
                    hits.add(f.getFileName() + ": " + m.group());
                }
            }
        }
        assertEquals(List.of(), hits);
    }

    private static String withoutCommentsAndStrings(String java) {
        return java.replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("//[^\\n]*", " ")
                .replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\"");
    }
}
