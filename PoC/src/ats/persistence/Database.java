package ats.persistence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Pattern;

/**
 * Owns the single JDBC connection to the SQLite database and the transaction boundaries
 * (ARCHITECTURE-PROPOSAL.md section 4.1, OPEN-DECISIONS.md D-30).
 *
 * Transactions are managed ONLY with SQL statements: BEGIN IMMEDIATE (BEGIN DEFERRED for a
 * read-only snapshot), COMMIT, ROLLBACK,
 * SAVEPOINT, ROLLBACK TO and RELEASE. JDBC auto-commit stays on for the whole life of the
 * connection; this class never calls setAutoCommit(false), commit(), rollback() or
 * setSavepoint(), because with the Xerial driver mixing the two styles fails
 * ("cannot start a transaction within a transaction"). Mappers must not start or end
 * transactions themselves: they run their SQL inside inTransaction(...).
 *
 * A Database is meant for ONE thread (the console thread). A JDBC connection is not safe
 * to share between threads, so every public method checks that it is called from the
 * thread that opened the database and throws IllegalStateException otherwise.
 */
public final class Database implements AutoCloseable {

    /** Default busy timeout: how long a writer waits for another connection's lock. */
    public static final int DEFAULT_BUSY_TIMEOUT_MS = 5000;

    /** Database work that returns a value. */
    @FunctionalInterface
    public interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    /** Database work that returns nothing. */
    @FunctionalInterface
    public interface VoidWork {
        void run(Connection connection) throws SQLException;
    }

    private static final Pattern SAVEPOINT_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    private static final int SQLITE_BUSY = 5;

    private final String url;
    private final int busyTimeoutMs;
    private final Thread owner;
    private Connection connection;     // null once closed
    private int depth = 0;             // 0 = no transaction; 1 = outermost; >1 = nested calls
    private boolean rollbackOnly = false;


    private Database(String url, int busyTimeoutMs) {
        this.url = url;
        this.busyTimeoutMs = busyTimeoutMs;
        this.owner = Thread.currentThread();
        this.connection = connect();
    }

    /** Opens (and creates if needed) a database file, for example data/ats.db. */
    public static Database openFile(Path file) {
        return openFile(file, DEFAULT_BUSY_TIMEOUT_MS);
    }

    // package-private: lets the tests use a short busy timeout
    static Database openFile(Path file, int busyTimeoutMs) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (java.io.IOException e) {
            throw new PersistenceException("cannot create the folder for " + file + ": " + e.getMessage(), e);
        }
        return new Database("jdbc:sqlite:" + file, busyTimeoutMs);
    }

    /** Opens a private in-memory database (used by the tests). It disappears when closed. */
    public static Database openInMemory() {
        return new Database("jdbc:sqlite::memory:", DEFAULT_BUSY_TIMEOUT_MS);
    }


    // ------------------------------------------------------------------ connection

    private Connection connect() {
        Connection c = null;
        try {
            c = DriverManager.getConnection(url);
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys = ON");
                s.execute("PRAGMA busy_timeout = " + busyTimeoutMs);
            }
            if (queryInt(c, "PRAGMA foreign_keys") != 1) {
                throw new PersistenceException("SQLite did not enable foreign keys on " + url);
            }
            return c;
        } catch (SQLException e) {
            closeQuietly(c);
            throw new PersistenceException("cannot open the database " + url + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            closeQuietly(c);
            throw e;
        }
    }

    /**
     * The connection, for mappers. Use it inside inTransaction(...) for writes; never call
     * setAutoCommit, commit, rollback or close on it.
     */
    public Connection connection() {
        checkUsable();
        return connection;
    }

    /** True while an inTransaction(...) call is running. */
    public boolean isInTransaction() {
        checkThread();
        return depth > 0;
    }

    public boolean isClosed() {
        return connection == null;
    }

    /** Closes the connection. An unfinished transaction is rolled back. Safe to call twice. */
    @Override
    public void close() {
        checkThread();
        if (connection == null) {
            return;
        }
        if (depth > 0) {
            try {
                execute("ROLLBACK");
            } catch (SQLException ignored) {
                // closing the connection discards the transaction anyway
            }
        }
        depth = 0;
        rollbackOnly = false;
        closeQuietly(connection);
        connection = null;
    }


    // ------------------------------------------------------------------ transactions

    /**
     * Runs work atomically and returns its result.
     * Outermost call: BEGIN IMMEDIATE, work, COMMIT (or ROLLBACK if anything fails).
     * Nested call: joins the open transaction (no second BEGIN, no own COMMIT); if the
     * nested work fails, the whole transaction becomes rollback-only, even if the caller
     * catches the exception.
     * RuntimeExceptions and Errors from work are rethrown unchanged; an SQLException is
     * wrapped once in a PersistenceException with the SQLException as cause.
     */
    public <T> T inTransaction(Work<T> work) {
        return transaction("BEGIN IMMEDIATE", work);
    }

    /**
     * Runs read-only work on one consistent snapshot: BEGIN DEFERRED, work, COMMIT (ROLLBACK on
     * failure). No write lock is taken: SQLite holds only a shared lock while the work reads, so a
     * read-only operation (the iCal export) sees one committed state and never blocks other programs
     * longer than its reads. The work must not write. Nested in an open transaction, it joins it.
     */
    public <T> T inReadTransaction(Work<T> work) {
        return transaction("BEGIN DEFERRED", work);
    }

    private <T> T transaction(String beginStatement, Work<T> work) {
        checkUsable();
        if (depth > 0) {
            return joinTransaction(work);
        }

        begin(beginStatement);   // throws PersistenceException if no transaction could be started
        depth = 1;
        rollbackOnly = false;
        try {
            T result;
            try {
                result = work.run(connection);
            } catch (SQLException e) {
                throw rollbackAndRethrow(wrap(e));
            } catch (RuntimeException e) {
                throw rollbackAndRethrow(e);
            } catch (Error e) {
                throw rollbackAndRethrow(e);
            }

            if (rollbackOnly) {
                throw rollbackAndRethrow(new PersistenceException(
                        "the transaction was rolled back because a nested operation failed"));
            }

            try {
                execute("COMMIT");
            } catch (SQLException e) {
                // e.g. SQLITE_BUSY on commit: the transaction is still open, so undo it
                throw rollbackAndRethrow(wrap(e));
            }
            return result;
        } finally {
            depth = 0;
            rollbackOnly = false;
        }
    }

    /** Same as inTransaction(Work), for work that returns nothing. */
    public void runInTransaction(VoidWork work) {
        inTransaction(c -> {
            work.run(c);
            return null;
        });
    }

    private <T> T joinTransaction(Work<T> work) {
        depth++;
        try {
            return work.run(connection);
        } catch (SQLException e) {
            rollbackOnly = true;
            throw wrap(e);
        } catch (RuntimeException | Error e) {
            rollbackOnly = true;
            throw e;
        } finally {
            depth--;
        }
    }

    private void begin(String beginStatement) {
        try {
            execute(beginStatement);
        } catch (SQLException e) {
            // no transaction was started, so there is nothing to roll back
            if (isBusy(e)) {
                throw new PersistenceException(
                        "the database is busy (another program is writing to it); nothing was changed, try again", e);
            }
            throw new PersistenceException("cannot start a transaction: " + describe(e), e);
        }
    }

    // rolls back the outermost transaction and returns the original exception to rethrow
    private <X extends Throwable> X rollbackAndRethrow(X original) {
        try {
            execute("ROLLBACK");
        } catch (SQLException e) {
            if (!noTransactionActive(e)) {
                // the connection is in an unknown state: keep the original error, reopen
                original.addSuppressed(e);
                reconnect(original);
            }
            // "no transaction is active": SQLite already rolled back by itself, nothing to do
        }
        return original;
    }

    private void reconnect(Throwable original) {
        closeQuietly(connection);
        connection = null;
        try {
            connection = connect();
        } catch (RuntimeException e) {
            original.addSuppressed(e);   // stays closed; later calls report it clearly
        }
    }


    // ------------------------------------------------------------------ savepoints

    /**
     * Runs work inside a savepoint of the current transaction (for example one CSV row).
     * Success: RELEASE. Failure: ROLLBACK TO + RELEASE, then the original exception is
     * rethrown; if that partial rollback succeeds the outer transaction can still commit.
     * Must be called inside inTransaction(...); the name must be a plain SQL identifier.
     */
    public <T> T savepoint(String name, Work<T> work) {
        checkUsable();
        if (name == null || !SAVEPOINT_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("invalid savepoint name: " + name);
        }
        if (depth == 0) {
            throw new IllegalStateException("savepoint(" + name + ") must be called inside inTransaction(...)");
        }

        try {
            execute("SAVEPOINT " + name);
        } catch (SQLException e) {
            rollbackOnly = true;
            throw wrap(e);
        }

        boolean rollbackOnlyBefore = rollbackOnly;
        depth++;
        try {
            T result = work.run(connection);
            execute("RELEASE " + name);
            return result;
        } catch (SQLException e) {
            throw undoSavepoint(name, wrap(e), rollbackOnlyBefore);
        } catch (RuntimeException e) {
            throw undoSavepoint(name, e, rollbackOnlyBefore);
        } catch (Error e) {
            throw undoSavepoint(name, e, rollbackOnlyBefore);
        } finally {
            depth--;
        }
    }

    /** Same as savepoint(String, Work), for work that returns nothing. */
    public void runInSavepoint(String name, VoidWork work) {
        savepoint(name, c -> {
            work.run(c);
            return null;
        });
    }

    private <X extends Throwable> X undoSavepoint(String name, X original, boolean rollbackOnlyBefore) {
        try {
            execute("ROLLBACK TO " + name);
            execute("RELEASE " + name);
            rollbackOnly = rollbackOnlyBefore;   // the failed part was undone; nested failures inside it do not count
        } catch (SQLException e) {
            original.addSuppressed(e);
            rollbackOnly = true;                 // could not undo the part: the whole transaction must not commit
        }
        return original;
    }


    // ------------------------------------------------------------------ helpers

    private void execute(String sql) throws SQLException {
        try (Statement s = connection.createStatement()) {
            s.execute(sql);
        }
    }

    private static int queryInt(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? r.getInt(1) : 0;
        }
    }

    private void checkThread() {
        if (Thread.currentThread() != owner) {
            throw new IllegalStateException("a Database must only be used by the thread that opened it");
        }
    }

    private void checkUsable() {
        checkThread();
        if (connection == null) {
            throw new PersistenceException("the database connection is closed");
        }
    }

    static PersistenceException wrap(SQLException e) {
        if (isBusy(e)) {
            return new PersistenceException("the database is busy (another program is using it); try again", e);
        }
        return new PersistenceException(describe(e), e);
    }

    // Xerial messages look like "[SQLITE_CONSTRAINT_TRIGGER] A RAISE function ... (time slot overlaps ...)":
    // keep the readable part in parentheses when there is one
    static String describe(SQLException e) {
        String m = e.getMessage();
        if (m == null) {
            return "database error";
        }
        int open = m.indexOf(" (");
        if (m.startsWith("[") && open > 0 && m.endsWith(")")) {
            return "database error: " + m.substring(open + 2, m.length() - 1);
        }
        return "database error: " + m;
    }

    private static boolean isBusy(SQLException e) {
        return (e.getErrorCode() & 0xff) == SQLITE_BUSY;
    }

    private static boolean noTransactionActive(SQLException e) {
        return e.getMessage() != null && e.getMessage().contains("no transaction is active");
    }

    private static void closeQuietly(Connection c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (SQLException ignored) {
            // nothing useful to do
        }
    }
}
