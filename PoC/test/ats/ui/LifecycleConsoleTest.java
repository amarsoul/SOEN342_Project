package ats.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.SystemDate;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Phase 3c end-to-end: the real program (Menu.launch) with scripted keyboard input on a temporary
// database, in three runs (each a restart): import and make availability, book, place two patients on
// the waiting list with different priorities, cancel, see the ranking, offer the slot by phone, record
// the unanswered call, offer it to the next patient, book that patient through UC1 (entry Scheduled);
// restart; set up resources as the clinic administrator, see the capacity limit the booking, reschedule
// another appointment (which frees the room); restart and check everything again.
class LifecycleConsoleTest {

    @TempDir
    Path dir;
    private Path db;
    private InputStream originalIn;
    private PrintStream originalOut;

    private record Run(int status, String out) {
        int at(String text) {
            int i = out.indexOf(text);
            assertTrue(i >= 0, "output should contain \"" + text + "\":\n" + out);
            return i;
        }

        int at(String text, int from) {
            int i = out.indexOf(text, from);
            assertTrue(i >= from, "output should contain \"" + text + "\" after position " + from + ":\n" + out);
            return i;
        }
    }

    @BeforeEach
    void keep() {
        db = dir.resolve("clinic.db");
        originalIn = System.in;
        originalOut = System.out;
        SystemDate.setTime(LocalTime.of(9, 5));
    }

    @AfterEach
    void restore() {
        System.setIn(originalIn);
        System.setOut(originalOut);
        SystemDate.setTime(null);
    }

    private Run run(List<String> input, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setIn(new ByteArrayInputStream((String.join("\n", input) + "\n").getBytes(StandardCharsets.UTF_8)));
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            return new Run(Menu.launch(args), out.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setIn(originalIn);
        }
    }

    private List<String> rows(String sql) {
        return TestApp.rows(db, sql);
    }

    private List<String> entries() {
        return rows("SELECT w.id || '|' || p.patient_code || '|' || w.priority || '|' || w.status || '|' "
                + "|| COALESCE((SELECT appointment_number FROM appointments WHERE id = w.resulting_appointment_id), '-') "
                + "FROM waiting_list_entries w JOIN patients p ON p.id = w.patient_id ORDER BY w.id");
    }

    private List<String> appointments() {
        return rows("SELECT a.appointment_number || '|' || p.patient_code || '|' || s.service_code || '|' || a.status || '|' "
                + "|| COALESCE(t.slot_code, '-') FROM appointments a JOIN patients p ON p.id = a.patient_id "
                + "JOIN service_types s ON s.id = a.service_type_id LEFT JOIN time_slots t ON t.id = a.time_slot_id "
                + "ORDER BY a.id");
    }

    @Test
    void waitingListOffersResourcesAndRescheduleAcrossRestarts() {
        String[] args = {"--today", "2026-11-30", "--db", db.toString()};

        // run 1 -------------------------------------------------------------------------------------
        Run first = run(List.of(
                // 1-2: fresh database, import, then Dr. Tremblay (HP1) on Dec 2 and 3 at 09:00 and 09:30,
                // Sophie Gagnon (HP3, ST3) on Dec 2 at 09:30
                "1", TestApp.SAMPLE_CSV.toString(),
                "4", "HP1", "Main Clinic", "2026-12-02", "2026-12-03", "D", "09:00", "10:00", "30", "y",
                "4", "HP3", "Main Clinic", "2026-12-02", "2026-12-02", "D", "09:30", "10:00", "30", "y",
                // 3: book Emilie Lavoie at Dr. Tremblay, Dec 2 09:00
                "5", "Lavoie", "ST1", "2026-12-02", "2026-12-02", "S0015", "y",
                // 4: two patients wait for Dr. Tremblay: Olivier Cote ROUTINE, then Thomas Girard HIGH
                "16", "1", "Cote", "HP1", "", "", "", "Wants an earlier visit", "ROUTINE",
                "16", "1", "Girard", "HP1", "", "", "", "Persistent cough", "HIGH",
                // 5-7: cancel A00001: S0015 is free and the eligible patients are ranked; no offer yet
                "15", "Lavoie", "A00001", "C", "y", "n",
                // 8: offer it to the first (Enter), 9: no answer, 10: offer it to the next (Enter)
                "16", "3", "S0015", "",
                "16", "5", "2",
                "16", "3", "S0015", "",
                // 11: Olivier Cote accepts: booked through UC1
                "5", "Cote", "ST1", "2026-12-02", "2026-12-02", "S0015", "y",
                // 12: his entry is Scheduled
                "16", "2", "y",
                "0"), "--today", "2026-11-30", "--db", db.toString(), "--setup-clinic-admin", "cadmin");

        assertEquals(0, first.status());
        first.at("Demo set-up: clinic administrator account cadmin created (no password).");
        first.at("14 slots imported");
        first.at("Saved: 4 time slots created.");
        first.at("Saved: 1 time slots created.");
        first.at("Appointment confirmed. Number: A00001");
        int cancelled = first.at("Appointment A00001 is CANCELLED.");
        int free = first.at("Slot S0015 is free again.", cancelled);
        int girard = first.at("Entry 2  PT3 Thomas Girard, HIGH, WAITING", free);
        first.at("Entry 1  PT2 Olivier Cote, ROUTINE, WAITING", girard);
        int offered = first.at("Slot S0015 (2026-12-02 09:00) is offered to Thomas Girard", girard);
        int unanswered = first.at("Entry 2 (Thomas Girard) did not answer; it is WAITING again", offered);
        first.at("(did not answer an offer of this slot)", unanswered);
        int next = first.at("Slot S0015 (2026-12-02 09:00) is offered to Olivier Cote", unanswered);
        int booked = first.at("Appointment confirmed. Number: A00002", next);
        first.at("Entry 1  PT2 Olivier Cote, ROUTINE, SCHEDULED (appointment A00002)", booked);
        assertTrue(!first.out().contains("Error:"), first.out());

        assertEquals(List.of("A00001|PT1|ST1|CANCELLED|-", "A00002|PT2|ST1|CONFIRMED|S0015"), appointments());
        assertEquals(List.of("1|PT2|ROUTINE|SCHEDULED|A00002", "2|PT3|HIGH|WAITING|-"), entries());
        assertEquals(List.of("add to waiting list", "add to waiting list", "cancel appointment", "offer not answered"),
                rows("SELECT action FROM activity_log_entries WHERE action IN ('add to waiting list', "
                        + "'cancel appointment', 'offer not answered', 'reschedule appointment') ORDER BY id"));

        // run 2 -------------------------------------------------------------------------------------
        Run second = run(List.of(
                // 13: after the restart: the list as it was
                "16", "2", "y",
                // 14: the clinic administrator adds a room needed by ST1 and ST3
                "10", "cadmin",
                "17", "2", "Exam room", "ROOM", "1", "Main Clinic",
                "17", "3", "ST1", "Exam room", "1",
                "17", "3", "ST3", "Exam room", "1",
                // 15: Lavoie at 09:30 holds the only room; Girard's ST3 at 09:30 finds no slot (then n)
                "10", "admin",
                "5", "Lavoie", "ST1", "2026-12-02", "2026-12-02", "S0016", "y",
                "5", "Girard", "ST3", "2026-12-02", "2026-12-02", "n",
                // 16: reschedule Lavoie's A00003 to Dec 3 09:00: S0016 and the room are free again
                "15", "Lavoie", "A00003", "R", "2026-12-03", "2026-12-03", "S0017", "y", "n",
                "5", "Girard", "ST3", "2026-12-02", "2026-12-02", "S0019", "y",
                "0"), args);

        assertEquals(0, second.status());
        second.at("Entry 1  PT2 Olivier Cote, ROUTINE, SCHEDULED (appointment A00002)");
        second.at("Entry 2  PT3 Thomas Girard, HIGH, WAITING");
        second.at("Resource added: Exam room");
        second.at("ST1 Family medicine consultation now needs 1 x Exam room (new requirement).");
        second.at("ST3 Primary care assessment now needs 1 x Exam room (new requirement).");
        int lavoie = second.at("Appointment confirmed. Number: A00003");
        int none = second.at("No slots available for this service and dates.", lavoie);
        int moved = second.at("Appointment rescheduled.", none);
        second.at("Slot S0016 is free again.", moved);
        second.at("Entry 2  PT3 Thomas Girard, HIGH, WAITING", moved);
        second.at("Appointment confirmed. Number: A00004", moved);
        assertTrue(!second.out().contains("Error:"), second.out());

        // run 3 -------------------------------------------------------------------------------------
        Run third = run(List.of("17", "1", "16", "2", "y", "0"), args);
        assertEquals(0, third.status());
        third.at("ST1 Family medicine consultation needs: 1 x Exam room");
        third.at("ST3 Primary care assessment needs: 1 x Exam room");
        third.at("Entry 1  PT2 Olivier Cote, ROUTINE, SCHEDULED (appointment A00002)");

        // 17-18: everything is stored once, consistently
        assertEquals(List.of("A00001|PT1|ST1|CANCELLED|-", "A00002|PT2|ST1|CONFIRMED|S0015",
                "A00003|PT1|ST1|CONFIRMED|S0017", "A00004|PT3|ST3|CONFIRMED|S0019"), appointments());
        assertEquals(List.of("1|PT2|ROUTINE|SCHEDULED|A00002", "2|PT3|HIGH|WAITING|-"), entries());
        assertEquals(List.of("A00003|Exam room", "A00004|Exam room"), rows("SELECT a.appointment_number || '|' || r.name "
                + "FROM appointment_resources ar JOIN appointments a ON a.id = ar.appointment_id "
                + "JOIN resources r ON r.id = ar.resource_id ORDER BY a.id"));
        assertEquals(List.of("2026-12-03 09:00"), rows("SELECT appointment_date || ' ' || start_time FROM appointments "
                + "WHERE appointment_number = 'A00003'"));
        assertEquals(1, TestApp.count(db, "SELECT COUNT(*) FROM activity_log_entries WHERE action = 'reschedule appointment'"));
        assertEquals("ok", rows("PRAGMA integrity_check").get(0));
        assertEquals(0, TestApp.count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
    }
}
