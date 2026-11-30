package ats.persistence;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

// Shared helpers for the persistence tests. Every test uses its own in-memory database or a
// file in a JUnit @TempDir, never PoC/data/ats.db.
final class SchemaFixture {

    private SchemaFixture() {
    }

    /** A new in-memory database with schema.sql installed. */
    static Database installedInMemory() {
        Database db = Database.openInMemory();
        new SchemaInstaller(db).ensureSchema();
        return db;
    }

    /** Minimal reference data: 1 location, 1 specialty, 2 professionals, 2 patients, 1 admin user, 3 service types. */
    static void seed(Database db) throws SQLException {
        exec(db, "INSERT INTO clinic_locations(id, name) VALUES (1, 'Main Clinic')");
        exec(db, "INSERT INTO medical_specialties(id, name) VALUES (1, 'Family Medicine')");
        exec(db, "INSERT INTO healthcare_professionals(id, professional_code, first_name, last_name, profession) VALUES "
                + "(1, 'HP1', 'Amelie', 'Tremblay', 'Dr.'), (2, 'HP2', 'Marc', 'Roy', 'Dr.')");
        exec(db, "INSERT INTO patients(id, patient_code, first_name, last_name) VALUES "
                + "(1, 'PT1', 'Emilie', 'Lavoie'), (2, 'PT2', 'Olivier', 'Cote')");
        exec(db, "INSERT INTO administrative_staff(id, employee_id, first_name, last_name) VALUES (1, 'E001', 'Admin', 'Staff')");
        exec(db, "INSERT INTO user_accounts(id, username, role, staff_id) VALUES (1, 'admin', 'ADMINISTRATIVE_STAFF', 1)");
        exec(db, "INSERT INTO service_types(id, service_code, name, duration_minutes, requires_referral, specialty_id) VALUES "
                + "(1, 'ST1', 'Family medicine consultation', 30, 0, 1), "
                + "(4, 'ST4', 'Minor procedure', 30, 0, 1), "
                + "(5, 'ST5', 'Small procedure', 30, 0, 1)");
    }

    static void exec(Database db, String sql) throws SQLException {
        try (Statement s = db.connection().createStatement()) {
            s.execute(sql);
        }
    }

    static int count(Database db, String sql) throws SQLException {
        return queryInt(db.connection(), sql);
    }

    static int queryInt(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? r.getInt(1) : 0;
        }
    }

    static String queryString(Database db, String sql) throws SQLException {
        try (Statement s = db.connection().createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? r.getString(1) : null;
        }
    }

    static void slot(Database db, int id, int professional, String date, String start, String end) throws SQLException {
        try (PreparedStatement p = db.connection().prepareStatement(
                "INSERT INTO time_slots(id, slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                        + "VALUES (?, ?, ?, 1, ?, ?, ?)")) {
            p.setInt(1, id);
            p.setString(2, String.format("S%04d", id));
            p.setInt(3, professional);
            p.setString(4, date);
            p.setString(5, start);
            p.setString(6, end);
            p.executeUpdate();
        }
    }

    /** Inserts a CONFIRMED (or other status) appointment that occupies a slot. */
    static void appointment(Database db, int id, Integer slot, Integer professional, int patient,
                            String date, String start, String end, String status, int serviceType) throws SQLException {
        try (PreparedStatement p = db.connection().prepareStatement(
                "INSERT INTO appointments(id, appointment_number, status, patient_id, booked_by_user_id, service_type_id, "
                        + "professional_id, time_slot_id, appointment_date, start_time, end_time) "
                        + "VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?)")) {
            p.setInt(1, id);
            p.setString(2, String.format("A%05d", id));
            p.setString(3, status);
            p.setInt(4, patient);
            p.setInt(5, serviceType);
            p.setObject(6, professional);
            p.setObject(7, slot);
            p.setString(8, date);
            p.setString(9, start);
            p.setString(10, end);
            p.executeUpdate();
        }
    }

    static void appointment(Database db, int id, int slot, int professional, int patient,
                            String date, String start, String end) throws SQLException {
        appointment(db, id, slot, professional, patient, date, start, end, "CONFIRMED", 1);
    }

    /** Asserts that SQLite rejects the statement; if expected is not null the message must contain it. */
    static SQLException assertRejected(Database db, String sql, String expected) {
        SQLException e = assertThrows(SQLException.class, () -> exec(db, sql), "should be rejected: " + sql);
        if (expected != null) {
            assertTrue(e.getMessage().contains(expected),
                    "expected a message containing '" + expected + "' but got: " + e.getMessage());
        }
        return e;
    }

    static void assertAccepted(Database db, String sql) {
        assertDoesNotThrow(() -> exec(db, sql), "should be accepted: " + sql);
    }
}
