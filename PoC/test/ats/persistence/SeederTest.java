package ats.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// C. The seed is written exactly once, only into a database created in the same transaction.
class SeederTest {

    @TempDir
    Path tmp;

    private static final String SEED_COUNTS = "SELECT (SELECT COUNT(*) FROM clinic_locations) || ',' || "
            + "(SELECT COUNT(*) FROM medical_specialties) || ',' || (SELECT COUNT(*) FROM service_types) || ',' || "
            + "(SELECT COUNT(*) FROM patients) || ',' || (SELECT COUNT(*) FROM clinical_records) || ',' || "
            + "(SELECT COUNT(*) FROM administrative_staff) || ',' || (SELECT COUNT(*) FROM user_accounts) || ',' || "
            + "(SELECT COUNT(*) FROM referrals)";

    @Test
    void firstRunSeedsOnceAndLaterRunsKeepTheSameRows() {
        Path file = tmp.resolve("ats.db");
        try (Database db = Database.openFile(file)) {
            assertEquals(Seeder.Outcome.NEW_DATABASE_SEEDED, Seeder.initialize(db));
        }
        // 1 location, 3 specialties, 3 services, 3 patients (+ records), 1 staff, 1 account, no referral (deferred)
        assertEquals(List.of("1,3,3,3,3,1,1,0"), TestApp.rows(file, SEED_COUNTS));
        List<String> ids = TestApp.rows(file, "SELECT id || patient_code FROM patients UNION ALL "
                + "SELECT id || service_code FROM service_types UNION ALL SELECT id || username FROM user_accounts");
        assertEquals(List.of("1PT1", "2PT2", "3PT3", "1ST1", "2ST2", "3ST3", "1admin"), ids);
        assertEquals(List.of("ST1|Family medicine consultation|30|0|Family Medicine",
                        "ST2|Cardiology consultation|60|1|Cardiology", "ST3|Primary care assessment|30|0|Primary Care"),
                TestApp.rows(file, "SELECT s.service_code, s.name, s.duration_minutes, s.requires_referral, m.name "
                        + "FROM service_types s JOIN medical_specialties m ON m.id = s.specialty_id ORDER BY s.id"));
        assertEquals(List.of("admin|ADMINISTRATIVE_STAFF|E001"), TestApp.rows(file, "SELECT u.username, u.role, s.employee_id "
                + "FROM user_accounts u JOIN administrative_staff s ON s.id = u.staff_id"));

        for (int i = 0; i < 2; i++) {
            try (Database db = Database.openFile(file)) {
                assertEquals(Seeder.Outcome.EXISTING_DATABASE, Seeder.initialize(db));
            }
        }
        assertEquals(List.of("1,3,3,3,3,1,1,0"), TestApp.rows(file, SEED_COUNTS));
        assertEquals(ids, TestApp.rows(file, "SELECT id || patient_code FROM patients UNION ALL "
                + "SELECT id || service_code FROM service_types UNION ALL SELECT id || username FROM user_accounts"));
        TestApp.assertIntegrity(file);
    }

    @Test
    void existingDataIsNeverOverwritten() {
        Path file = tmp.resolve("ats.db");
        try (TestApp app = TestApp.start(file)) {
            app.importSample();
        }
        try (TestApp app = TestApp.start(file)) {
            assertEquals(Seeder.Outcome.EXISTING_DATABASE, app.outcome);
            assertEquals(14, app.reg().timeSlots().getAll().size());
        }
        assertEquals(List.of("1,5,3,3,3,1,1,0"), TestApp.rows(file, SEED_COUNTS));
    }

    @Test
    void installedButEmptyDatabaseIsNotSeeded() {
        Path file = tmp.resolve("empty-schema.db");
        try (Database db = Database.openFile(file)) {
            new SchemaInstaller(db).ensureSchema();   // schema only, as another tool could have done
        }
        try (Database db = Database.openFile(file)) {
            assertEquals(Seeder.Outcome.EXISTING_DATABASE, Seeder.initialize(db));
            PersistenceException e = assertThrows(PersistenceException.class, () -> ats.controller.Console.open(db, "admin"));
            assertTrue(e.getMessage().contains("no user account admin"), e.getMessage());
        }
        assertEquals(List.of("0,0,0,0,0,0,0,0"), TestApp.rows(file, SEED_COUNTS));
    }

    @Test
    void partialOrForeignDatabaseIsRefusedAndNotSeeded() {
        Path file = tmp.resolve("partial.db");
        try (Database db = Database.openFile(file)) {
            SchemaFixture.exec(db, "CREATE TABLE patients (id INTEGER PRIMARY KEY, patient_code TEXT)");
            SchemaFixture.exec(db, "INSERT INTO patients(patient_code) VALUES ('X1')");
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
        try (Database db = Database.openFile(file)) {
            assertThrows(PersistenceException.class, () -> Seeder.initialize(db));
        }
        assertEquals(1, TestApp.count(file, "SELECT COUNT(*) FROM sqlite_master"));
        assertEquals(List.of("X1"), TestApp.rows(file, "SELECT patient_code FROM patients"));
    }
}
