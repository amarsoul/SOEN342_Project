package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Priority;
import ats.domain.Repetition;
import ats.domain.SystemDate;
import ats.domain.WaitingListEntry;
import ats.persistence.Seeder;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

// Shared set-up of the Phase 3c tests (synthetic data only). "Today" is Monday 2026-11-30, 09:05.
// After open(): the sample CSV (S0001-S0014), extra.csv with HP6 Dr. Julie Martin (Family Medicine, so
// she provides ST1; S0015 on 2026-12-02 09:00-09:30) and HP7 Dr. Paul Lefebvre (Cardiology, ST2; S0016 on
// 2026-12-03 10:00-11:00), then UC5: HP1 Dr. Tremblay on 2026-12-02 09:00-10:00 in two slots (S0017
// 09:00, S0018 09:30) and HP3 Sophie Gagnon (ST3) on 2026-12-02 09:00-09:30 (S0019).
// HP2 Dr. Bouchard (ST2) has S0011 on 2026-12-01 10:00-11:00.
// Accounts: admin (seeded staff), atremblay (HP1), cadmin (clinic administrator, demo set-up).
final class Ward {

    static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    static final LocalDate DEC_2 = LocalDate.of(2026, 12, 2);
    static final LocalDate DEC_3 = LocalDate.of(2026, 12, 3);
    static final LocalDate DEC_4 = LocalDate.of(2026, 12, 4);
    static final String MARTIN_0900 = "S0015";
    static final String LEFEBVRE_DEC3 = "S0016";
    static final String TREMBLAY_0900 = "S0017";
    static final String TREMBLAY_0930 = "S0018";
    static final String GAGNON_0900 = "S0019";
    static final String BOUCHARD_DEC1 = "S0011";

    private Ward() {
    }

    // a fresh file as described above; the current user is admin
    static TestApp open(Path file) {
        TestApp app = Clinic.open(file);
        assertEquals(14, app.importSample().imported());
        Path csv = TestApp.writeCsv(file.getParent(), "extra.csv", "First Name,Last Name,Title,Specialty,Date,Start,End",
                "Julie,Martin,Dr.,Family Medicine,2026-12-02,09:00,09:30",
                "Paul,Lefebvre,Dr.,Cardiology,2026-12-03,10:00,11:00");
        assertEquals(2, app.console.importAvailability(csv.toString()).imported());
        availability(app, "HP1", LocalTime.of(9, 0), LocalTime.of(10, 0));
        availability(app, "HP3", LocalTime.of(9, 0), LocalTime.of(9, 30));
        app.console.createProfessionalAccount("HP1", "atremblay");
        assertTrue(Seeder.addClinicAdministrator(app.db, "cadmin"));
        app = restart(app, "admin");
        assertEquals(List.of("S0015|HP6", "S0016|HP7", "S0017|HP1", "S0018|HP1", "S0019|HP3"),
                app.rows("SELECT t.slot_code || '|' || h.professional_code FROM time_slots t JOIN healthcare_professionals h "
                        + "ON h.id = t.professional_id WHERE t.id > 14 ORDER BY t.id"));
        return app;
    }

    private static void availability(TestApp app, String hp, LocalTime start, LocalTime end) {
        app.console.startAvailability(hp);
        app.console.specifyAvailability("Main Clinic", DEC_2, DEC_2, Repetition.DAILY, Set.of(), null, start, end, 30);
        app.console.confirmAvailability();
    }

    // restarts the program on the same file (clock back to 09:05) and works as username
    static TestApp restart(TestApp app, String username) {
        app.close();
        TestApp again = Clinic.open(app.file);
        if (!username.equals("admin")) {
            again.console.switchUser(username);
        }
        return again;
    }

    // CO28 as staff, at the given time of day; returns the new entry's id
    static long place(TestApp app, String patientId, String professionalId, String specialty, String serviceType,
                      LocalDate from, LocalDate to, Priority priority, LocalTime at) {
        SystemDate.setTime(at);
        WaitingListEntry w = app.console.requestWaitingListPlacement(patientId, professionalId, specialty, serviceType,
                from, to, "Wants an earlier appointment", priority);
        SystemDate.setTime(Clinic.NINE_05);
        return w.getDbId();
    }

    static String book(TestApp app, String patientId, String serviceType, LocalDate date, String slotId) {
        return app.book(patientId, serviceType, date, date, slotId);
    }

    static List<Long> ids(List<WaitingListEntry> entries) {
        return entries.stream().map(WaitingListEntry::getDbId).toList();
    }

    static String status(TestApp app, long entryId) {
        return app.rows("SELECT status || '|' || COALESCE((SELECT slot_code FROM time_slots WHERE id = offered_slot_id), '-') "
                + "|| '|' || COALESCE((SELECT appointment_number FROM appointments WHERE id = resulting_appointment_id), '-') "
                + "FROM waiting_list_entries WHERE id = " + entryId).get(0);
    }

    static long logs(TestApp app, String action) {
        return app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = '" + action + "'");
    }

    static String message(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected a refusal");
    }
}
