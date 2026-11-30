package ats.persistence;

import static ats.persistence.SchemaFixture.appointment;
import static ats.persistence.SchemaFixture.assertAccepted;
import static ats.persistence.SchemaFixture.assertRejected;
import static ats.persistence.SchemaFixture.count;
import static ats.persistence.SchemaFixture.exec;
import static ats.persistence.SchemaFixture.queryString;
import static ats.persistence.SchemaFixture.seed;
import static ats.persistence.SchemaFixture.slot;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

// Installs resources/schema.sql with the real Xerial driver (in memory) and checks that the
// database itself enforces the rules of the approved schema (OCL rules 1-6 and the D-31 triggers).
// Ported from the planning validation scripts (test_schema.py, test_corrections.py); not every one of
// their checks is repeated here, see the Task 2 report.
class SchemaTest {

    private Database db;

    @BeforeEach
    void open() throws SQLException {
        db = SchemaFixture.installedInMemory();
        seed(db);
    }

    @AfterEach
    void close() {
        db.close();
    }

    // ------------------------------------------------------------------ installation

    @Nested
    @DisplayName("installation")
    class Installation {

        @Test
        void createsTwentyThreeTablesElevenTriggersSeventeenIndexes() throws SQLException {
            String objects = "SELECT COUNT(*) FROM sqlite_master WHERE type = '%s' AND name NOT LIKE 'sqlite\\_%%' ESCAPE '\\'";
            assertEquals(23, count(db, String.format(objects, "table")));
            assertEquals(11, count(db, String.format(objects, "trigger")));
            assertEquals(17, count(db, String.format(objects, "index")));   // named indexes only, no sqlite_autoindex_*
            assertEquals(0, count(db, String.format(objects, "view")));
        }

        @Test
        void scriptDefinesTheSameCounts() {
            SchemaInstaller installer = new SchemaInstaller(db);
            assertEquals(23, installer.expectedCount("table"));
            assertEquals(11, installer.expectedCount("trigger"));
            assertEquals(17, installer.expectedCount("index"));
        }

        @Test
        void foreignKeysAreOnAndConsistent() throws SQLException {
            assertEquals(1, count(db, "PRAGMA foreign_keys"));
            assertEquals(0, count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
            assertEquals("ok", queryString(db, "PRAGMA integrity_check"));
        }

        @Test
        void foreignKeyIsEnforced() {
            assertRejected(db, "INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                    + "VALUES ('S9', 99, 1, '2026-12-10', '09:00', '09:30')", "FOREIGN KEY");
        }

        @Test
        void secondInitialisationKeepsTheData() throws SQLException {
            assertEquals(SchemaInstaller.Result.ALREADY_INSTALLED, new SchemaInstaller(db).ensureSchema());
            assertEquals(2, count(db, "SELECT COUNT(*) FROM patients"));
            assertEquals(1, count(db, "PRAGMA user_version"));
        }

        @Test
        void failedInitialisationLeavesNoSchema() throws SQLException {
            try (Database empty = Database.openInMemory()) {
                String script = SchemaInstaller.loadResource(SchemaInstaller.SCHEMA_RESOURCE)
                        + "\nCREATE TABLE zz_broken (id INTEGER REFERENCES);\n";
                SchemaInstaller broken = new SchemaInstaller(empty, script, "broken.sql");
                assertThrows(PersistenceException.class, broken::ensureSchema);
                assertEquals(0, count(empty, "SELECT COUNT(*) FROM sqlite_master"));
                assertEquals(0, count(empty, "PRAGMA user_version"));
            }
        }
    }

    // ------------------------------------------------------------------ OCL rule 1: start < end

    @Test
    void appointmentMustStartBeforeItEnds() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        assertThrows(SQLException.class,
                () -> appointment(db, 1, 1, 1, 1, "2026-12-10", "09:30", "09:00"));
        assertThrows(SQLException.class,
                () -> appointment(db, 2, 1, 1, 1, "2026-12-10", "09:00", "09:00"));
        assertRejected(db, "INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                + "VALUES ('S9', 1, 1, '2026-12-11', '10:00', '09:00')", "CHECK");
    }

    // ------------------------------------------------------------------ OCL rule 4: within availability

    @Test
    void appointmentOutsideItsSlotIsRejected() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        SQLException e = assertThrows(SQLException.class,
                () -> appointment(db, 1, 1, 1, 1, "2026-12-10", "09:15", "09:45"));
        assertContains(e, "not within the time slot");
        e = assertThrows(SQLException.class,
                () -> appointment(db, 2, 1, 1, 1, "2026-12-11", "09:00", "09:30"));
        assertContains(e, "not within the time slot");

        appointment(db, 3, 1, 1, 1, "2026-12-10", "09:00", "09:30");
        assertRejected(db, "UPDATE appointments SET end_time = '09:40' WHERE id = 3", "not within the time slot");
    }

    @Test
    void occupiedSlotCannotStopContainingItsAppointment() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        appointment(db, 1, 1, 1, 1, "2026-12-10", "09:00", "09:30");

        assertRejected(db, "UPDATE time_slots SET start_time = '09:05' WHERE id = 1", "no longer contain");
        assertRejected(db, "UPDATE time_slots SET end_time = '09:25' WHERE id = 1", "no longer contain");
        assertRejected(db, "UPDATE time_slots SET slot_date = '2026-12-11' WHERE id = 1", "no longer contain");
        assertRejected(db, "UPDATE time_slots SET professional_id = 2 WHERE id = 1", "no longer contain");

        assertAccepted(db, "UPDATE time_slots SET end_time = '09:45' WHERE id = 1");   // still contains it
        assertEquals("09:45", queryString(db, "SELECT end_time FROM time_slots WHERE id = 1"));
        assertEquals("09:30", queryString(db, "SELECT end_time FROM appointments WHERE id = 1"));
    }

    @Test
    void appointmentCannotUseAnotherProfessionalsSlot() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");   // slot of HP1
        SQLException e = assertThrows(SQLException.class,
                () -> appointment(db, 1, 1, 2, 1, "2026-12-10", "09:00", "09:30"));   // scheduled with HP2
        assertContains(e, "FOREIGN KEY");
    }

    // ------------------------------------------------------------------ OCL rule 5: no professional double booking

    @Test
    void overlappingSlotsOfAProfessionalAreRejected() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        SQLException e = assertThrows(SQLException.class, () -> slot(db, 2, 1, "2026-12-10", "09:15", "09:45"));
        assertContains(e, "overlaps");
        e = assertThrows(SQLException.class, () -> slot(db, 3, 1, "2026-12-10", "08:00", "10:00"));
        assertContains(e, "overlaps");

        slot(db, 4, 1, "2026-12-10", "10:00", "10:30");
        assertRejected(db, "UPDATE time_slots SET start_time = '09:20' WHERE id = 4", "overlaps");
    }

    @Test
    void backToBackSlotsAreAccepted() throws SQLException {   // half-open intervals
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        slot(db, 2, 1, "2026-12-10", "09:30", "10:00");
        slot(db, 3, 1, "2026-12-10", "08:30", "09:00");
        slot(db, 4, 2, "2026-12-10", "09:00", "09:30");   // other professional, same time
        assertEquals(4, count(db, "SELECT COUNT(*) FROM time_slots"));
    }

    @Test
    void twoAppointmentsCannotOccupyTheSameSlot() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        appointment(db, 1, 1, 1, 1, "2026-12-10", "09:00", "09:30");
        SQLException e = assertThrows(SQLException.class,
                () -> appointment(db, 2, 1, 1, 2, "2026-12-10", "09:00", "09:30"));
        assertContains(e, "UNIQUE");
    }

    // ------------------------------------------------------------------ OCL rules 2 and 3: referrals

    private static final String REFERRAL = "INSERT INTO referrals(referral_number, patient_id, issued_by_professional_id, "
            + "requested_specialty_id, requested_professional_id, clinical_reason, priority, status, date_issued) VALUES ";

    @Test
    void referralNeedsAReferringProfessional() {
        assertRejected(db, REFERRAL + "('R1', 1, NULL, 1, NULL, 'knee pain', 'ROUTINE', 'OPEN', '2026-12-01')", "NOT NULL");
    }

    @Test
    void referralNeedsASpecialtyOrAProfessional() {
        assertRejected(db, REFERRAL + "('R1', 1, 1, NULL, NULL, 'knee pain', 'ROUTINE', 'OPEN', '2026-12-01')", "CHECK");
    }

    @Test
    void validReferralsAreAccepted() throws SQLException {
        assertAccepted(db, REFERRAL + "('R1', 1, 1, 1, NULL, 'knee pain', 'ROUTINE', 'OPEN', '2026-12-01')");
        assertAccepted(db, REFERRAL + "('R2', 1, 1, NULL, 2, 'follow-up', 'HIGH', 'OPEN', '2026-12-01')");
        assertAccepted(db, REFERRAL + "('R3', 2, 2, 1, 1, 'urgent review', 'URGENT', 'OPEN', '2026-12-01')");
        assertEquals(3, count(db, "SELECT COUNT(*) FROM referrals"));
    }

    // ------------------------------------------------------------------ OCL rule 6 and D-31: resource quantity

    @Test
    void requirementAboveResourceQuantityIsRejected() throws SQLException {
        exec(db, "INSERT INTO resources(id, name, type, quantity) VALUES (1, 'Procedure room', 'ROOM', 2)");
        assertRejected(db, "INSERT INTO resource_requirements VALUES (4, 1, 3)", "exceeds the resource quantity");
        assertAccepted(db, "INSERT INTO resource_requirements VALUES (4, 1, 2)");
        assertRejected(db, "UPDATE resource_requirements SET quantity_needed = 3 WHERE service_type_id = 4",
                "exceeds the resource quantity");
    }

    @Test
    void resourceQuantityCannotDropBelowARequirement() throws SQLException {
        exec(db, "INSERT INTO resources(id, name, type, quantity) VALUES (1, 'Procedure room', 'ROOM', 3)");
        exec(db, "INSERT INTO resource_requirements VALUES (4, 1, 2)");
        assertRejected(db, "UPDATE resources SET quantity = 1 WHERE id = 1", "quantityNeeded of a service requirement");
        assertAccepted(db, "UPDATE resources SET quantity = 2 WHERE id = 1");
    }

    // two overlapping CONFIRMED appointments (HP1 and HP2, 09:00-09:30) each using 1 unit of resource 1
    private void twoOverlappingAllocations(int quantity) throws SQLException {
        exec(db, "INSERT INTO resources(id, name, type, quantity) VALUES (1, 'ECG machine', 'EQUIPMENT', " + quantity + ")");
        exec(db, "INSERT INTO resource_requirements VALUES (4, 1, 1)");
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        slot(db, 2, 2, "2026-12-10", "09:00", "09:30");
        appointment(db, 1, 1, 1, 1, "2026-12-10", "09:00", "09:30", "CONFIRMED", 4);
        appointment(db, 2, 2, 2, 2, "2026-12-10", "09:00", "09:30", "CONFIRMED", 4);
        exec(db, "INSERT INTO appointment_resources VALUES (1, 1), (2, 1)");
    }

    @Test
    void resourceQuantityCannotDropBelowActiveOverlappingUse() throws SQLException {
        twoOverlappingAllocations(2);
        assertRejected(db, "UPDATE resources SET quantity = 1 WHERE id = 1", "active overlapping appointments");
        assertEquals(2, count(db, "SELECT quantity FROM resources WHERE id = 1"));
    }

    @Test
    void resourceQuantityIncreaseIsAccepted() throws SQLException {
        twoOverlappingAllocations(2);
        assertAccepted(db, "UPDATE resources SET quantity = 5 WHERE id = 1");
        assertAccepted(db, "UPDATE resources SET quantity = 2 WHERE id = 1");   // still enough
    }

    @Test
    void cancelledAppointmentsAreNotCounted() throws SQLException {
        twoOverlappingAllocations(2);
        exec(db, "UPDATE appointments SET status = 'CANCELLED', time_slot_id = NULL WHERE id = 2");
        assertAccepted(db, "UPDATE resources SET quantity = 1 WHERE id = 1");
    }

    @Test
    void backToBackAllocationsDoNotOverlap() throws SQLException {
        exec(db, "INSERT INTO resources(id, name, type, quantity) VALUES (1, 'ECG machine', 'EQUIPMENT', 2)");
        exec(db, "INSERT INTO resource_requirements VALUES (4, 1, 1)");
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        slot(db, 2, 2, "2026-12-10", "09:30", "10:00");
        appointment(db, 1, 1, 1, 1, "2026-12-10", "09:00", "09:30", "CONFIRMED", 4);
        appointment(db, 2, 2, 2, 2, "2026-12-10", "09:30", "10:00", "CONFIRMED", 4);
        exec(db, "INSERT INTO appointment_resources VALUES (1, 1), (2, 1)");
        assertAccepted(db, "UPDATE resources SET quantity = 1 WHERE id = 1");   // 09:30 end touches 09:30 start
    }

    // ------------------------------------------------------------------ waiting list

    private static final String ENTRY = "INSERT INTO waiting_list_entries(patient_id, added_by_user_id, "
            + "requested_professional_id, reason, priority, status, date_requested, offered_slot_id, resulting_appointment_id) VALUES ";

    @Test
    void waitingListStatusAndOfferRules() throws SQLException {
        slot(db, 1, 1, "2026-12-10", "09:00", "09:30");
        assertAccepted(db, ENTRY + "(1, 1, 1, 'earlier date', 'ROUTINE', 'WAITING', '2026-12-01T10:00', NULL, NULL)");
        assertRejected(db, ENTRY + "(1, 1, 1, 'x', 'ROUTINE', 'OFFERED', '2026-12-01T10:00', NULL, NULL)", "CHECK");
        assertRejected(db, ENTRY + "(1, 1, 1, 'x', 'ROUTINE', 'WAITING', '2026-12-01T10:00', 1, NULL)", "CHECK");
        assertRejected(db, ENTRY + "(1, 1, 1, 'x', 'ROUTINE', 'SCHEDULED', '2026-12-01T10:00', NULL, NULL)", "CHECK");
        assertRejected(db, ENTRY + "(1, 1, 1, 'x', 'ROUTINE', 'PENDING', '2026-12-01T10:00', NULL, NULL)", "CHECK");
        assertRejected(db, ENTRY + "(1, 1, 1, 'x', 'SOON', 'WAITING', '2026-12-01T10:00', NULL, NULL)", "CHECK");
        assertAccepted(db, ENTRY + "(2, 1, 1, 'offer', 'URGENT', 'OFFERED', '2026-12-01T10:00', 1, NULL)");
        // one slot is offered to at most one entry
        assertRejected(db, ENTRY + "(1, 1, 1, 'offer', 'HIGH', 'OFFERED', '2026-12-01T10:00', 1, NULL)", "UNIQUE");
        // no criterion at all
        assertRejected(db, "INSERT INTO waiting_list_entries(patient_id, added_by_user_id, reason, priority, status, date_requested) "
                + "VALUES (1, 1, 'x', 'ROUTINE', 'WAITING', '2026-12-01T10:00')", "CHECK");
    }

    // ------------------------------------------------------------------ activity log

    @Test
    void activityLogIsAppendOnly() throws SQLException {
        exec(db, "INSERT INTO activity_log_entries(id, logged_at, action, record_type, performed_by_user_id, patient_id) "
                + "VALUES (1, '2026-12-01T10:00', 'BOOK', 'Appointment', 1, 1)");
        assertRejected(db, "UPDATE activity_log_entries SET action = 'CHANGED' WHERE id = 1", "cannot be changed");
        assertRejected(db, "DELETE FROM activity_log_entries WHERE id = 1", "cannot be deleted");
        assertEquals("BOOK", queryString(db, "SELECT action FROM activity_log_entries WHERE id = 1"));
    }

    private static void assertContains(SQLException e, String expected) {
        if (!e.getMessage().contains(expected)) {
            throw new AssertionError("expected a message containing '" + expected + "' but got: " + e.getMessage());
        }
    }
}
