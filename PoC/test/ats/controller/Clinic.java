package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ats.TestApp;
import ats.domain.Repetition;
import ats.domain.SystemDate;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;

// Shared set-up of the Phase 3a tests (synthetic sample data only). "Today" is Monday 2026-11-30,
// the clock is fixed at 09:05, so every stored date and time is predictable.
//   A00001: PT1 Emilie Lavoie, ST1, HP1 Dr. Tremblay, slot S0009 (2026-11-30 09:00-09:30)
//   A00002: PT2 Olivier Cote, ST3, HP3 Sophie Gagnon, slot S0015 (2026-11-30 10:00-10:30, made with UC5)
//   accounts: admin (seeded staff), atremblay (HP1), sgagnon (HP3), created by admin
final class Clinic {

    static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    static final LocalTime NINE_05 = LocalTime.of(9, 5);

    private Clinic() {
    }

    // starts (or restarts) the program on file, as admin, on 2026-11-30 at 09:05
    static TestApp open(Path file) {
        TestApp app = TestApp.start(file);
        SystemDate.setToday(NOV_30);
        SystemDate.setTime(NINE_05);
        return app;
    }

    // the administrative workflows of Iteration II, done as admin, then the two professional accounts
    static void prepare(TestApp app) {
        assertEquals(14, app.importSample().imported());
        app.console.startAvailability("HP3");
        app.console.specifyAvailability("Main Clinic", NOV_30, NOV_30, Repetition.DAILY, Set.of(), null,
                LocalTime.of(10, 0), LocalTime.of(10, 30), 30);
        assertEquals(1, app.console.confirmAvailability());
        assertEquals("A00001", app.book("PT1", "ST1", NOV_30, NOV_30, "S0009"));
        assertEquals("A00002", app.book("PT2", "ST3", NOV_30, NOV_30, "S0015"));
        app.console.createProfessionalAccount("HP1", "atremblay");
        app.console.createProfessionalAccount("HP3", "sgagnon");
    }

    // Register Patient Arrival as the current (staff) user
    static void arrive(TestApp app, String patientId, String appointmentNumber) {
        app.console.findTodaysAppointments(patientId);
        app.console.registerArrival(appointmentNumber);
    }

    // a fresh file prepared, with PT1's arrival registered and atremblay as the current user
    static TestApp arrivedAndWithTremblay(Path file) {
        TestApp app = open(file);
        prepare(app);
        arrive(app, "PT1", "A00001");
        app.console.switchUser("atremblay");
        return app;
    }

    static void reset() {
        SystemDate.setTime(null);
    }

    // SQL from "another program" (a raw connection), for example a trigger that makes a save fail
    static void exec(Path file, String sql) {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    // makes every statement of this kind fail until dropTrigger (simulated database failure)
    static void failOn(Path file, String event) {
        exec(file, "CREATE TRIGGER test_failure " + event + " BEGIN SELECT RAISE(ABORT, 'simulated failure'); END");
    }

    static void dropTrigger(Path file) {
        exec(file, "DROP TRIGGER test_failure");
    }

    // the Phase 3a integrity checks (a REQUESTED row is allowed only as a follow-up request)
    static void assertClinicalIntegrity(Path file) {
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
        assertEquals("ok", TestApp.rows(file, "PRAGMA integrity_check").get(0));
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED' "
                + "AND follow_up_of_consultation_id IS NULL"), "unfinished booking stored");
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED' "
                + "AND (time_slot_id IS NOT NULL OR professional_id IS NOT NULL OR appointment_number IS NOT NULL)"),
                "follow-up request holding a slot");
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM consultations c JOIN appointments a "
                + "ON a.id = c.appointment_id JOIN clinical_records r ON r.id = c.clinical_record_id "
                + "WHERE r.patient_id <> a.patient_id"), "consultation in another patient's record");
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM consultations c JOIN appointments a "
                + "ON a.id = c.appointment_id WHERE (c.end_time IS NULL) <> (a.status = 'ARRIVED')"),
                "consultation end and appointment status disagree");
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM (SELECT time_slot_id FROM appointments "
                + "WHERE time_slot_id IS NOT NULL GROUP BY time_slot_id HAVING COUNT(*) > 1)"), "double booked slot");
    }
}
