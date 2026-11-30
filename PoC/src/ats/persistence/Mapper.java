package ats.persistence;

import ats.domain.DomainObject;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

// Common code of the Data Mappers (Layer Supertype of the persistence layer).
// A mapper only runs SQL on Database.connection(); it never begins, commits or rolls back a
// transaction and never closes the connection: Console calls it inside Database.inTransaction(...).
// Values are always bound as PreparedStatement parameters. SQL errors become PersistenceException
// with a message that says what could not be done.
abstract class Mapper {

    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    protected final Database db;

    Mapper(Database db) {
        this.db = db;
    }

    @FunctionalInterface
    interface RowReader {
        void read(ResultSet row) throws SQLException;
    }

    // INSERT one row and return its generated id (rowid)
    protected long insert(String what, String sql, Object... params) {
        try (PreparedStatement p = db.connection().prepareStatement(sql)) {
            bind(p, params);
            p.executeUpdate();
            try (Statement s = db.connection().createStatement();
                 ResultSet r = s.executeQuery("SELECT last_insert_rowid()")) {
                r.next();
                return r.getLong(1);
            }
        } catch (SQLException e) {
            throw fail("save " + what, e);
        }
    }

    // INSERT, UPDATE or DELETE; returns the number of rows changed
    protected int execute(String what, String sql, Object... params) {
        try (PreparedStatement p = db.connection().prepareStatement(sql)) {
            bind(p, params);
            return p.executeUpdate();
        } catch (SQLException e) {
            throw fail(what, e);
        }
    }

    protected void query(String what, String sql, RowReader reader, Object... params) {
        try (PreparedStatement p = db.connection().prepareStatement(sql)) {
            bind(p, params);
            try (ResultSet r = p.executeQuery()) {
                while (r.next()) {
                    reader.read(r);
                }
            }
        } catch (SQLException e) {
            throw fail(what, e);
        }
    }

    protected long queryLong(String what, String sql, Object... params) {
        long[] result = {0};
        query(what, sql, r -> result[0] = r.getLong(1), params);
        return result[0];
    }

    protected boolean exists(String what, String sql, Object... params) {
        boolean[] found = {false};
        query(what, sql, r -> found[0] = true, params);
        return found[0];
    }

    static PersistenceException fail(String what, SQLException e) {
        if ((e.getErrorCode() & 0xff) == 5) {   // SQLITE_BUSY
            return Database.wrap(e);
        }
        return new PersistenceException("cannot " + what + " (" + Database.describe(e) + ")", e);
    }

    // the database id of an object that must already be saved
    static long id(DomainObject o, String what) {
        if (o == null || o.getDbId() == null) {
            throw new PersistenceException("cannot save: " + what + " is not saved in the database yet");
        }
        return o.getDbId();
    }

    static Long idOrNull(DomainObject o, String what) {
        return o == null ? null : id(o, what);
    }

    static <T> T resolve(java.util.Map<Long, T> loaded, long id, String what) {
        T o = loaded.get(id);
        if (o == null) {
            throw new PersistenceException("inconsistent database: " + what + " " + id + " not found");
        }
        return o;
    }

    static <T> T resolveOrNull(java.util.Map<Long, T> loaded, ResultSet r, String column, String what) throws SQLException {
        long id = r.getLong(column);
        if (r.wasNull()) {
            return null;
        }
        return resolve(loaded, id, what);
    }

    private static void bind(PreparedStatement p, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object v = params[i];
            int n = i + 1;
            if (v == null) {
                p.setNull(n, Types.NULL);
            } else if (v instanceof LocalDate d) {
                p.setString(n, d.toString());
            } else if (v instanceof LocalTime t) {
                p.setString(n, t.format(TIME));
            } else if (v instanceof LocalDateTime t) {
                p.setString(n, t.format(TIMESTAMP));
            } else if (v instanceof Enum<?> e) {
                p.setString(n, e.name());
            } else if (v instanceof Boolean b) {
                p.setInt(n, b ? 1 : 0);
            } else if (v instanceof Long l) {
                p.setLong(n, l);
            } else if (v instanceof Integer x) {
                p.setInt(n, x);
            } else {
                p.setString(n, v.toString());
            }
        }
    }

    static LocalDate date(ResultSet r, String column) throws SQLException {
        String s = r.getString(column);
        return s == null ? null : LocalDate.parse(s);
    }

    static LocalTime time(ResultSet r, String column) throws SQLException {
        String s = r.getString(column);
        return s == null ? null : LocalTime.parse(s);
    }

    static LocalDateTime timestamp(ResultSet r, String column) throws SQLException {
        String s = r.getString(column);
        return s == null ? null : LocalDateTime.parse(s);
    }

    static Integer intOrNull(ResultSet r, String column) throws SQLException {
        int v = r.getInt(column);
        return r.wasNull() ? null : v;
    }

    static <E extends Enum<E>> E enumValue(Class<E> type, String value, String what) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new PersistenceException("inconsistent database: unknown " + what + " " + value);
        }
    }
}
