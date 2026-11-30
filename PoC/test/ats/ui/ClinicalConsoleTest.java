package ats.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

// Part I end-to-end: the real program (Menu.launch) with scripted keyboard input on a temporary
// database: book, create the professional's account, register the arrival, record and complete the
// consultation with notes, exit, restart, and check what each account can see.
class ClinicalConsoleTest {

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

    @Test
    void bookArriveConsultRestartAndCheckAccess() {
        Run first = run(List.of(
                "1", TestApp.SAMPLE_CSV.toString(),
                "5", "Lavoie", "ST1", "2026-11-30", "2026-11-30", "S0009", "y",
                "7", "HP1", "atremblay",
                "6", "Lavoie", "A00001",
                "10", "atremblay",
                "8", "A00001",
                "1", "Cough for three days", "No fever", ".",
                "2", "J06.9", "Acute upper respiratory infection",
                "3", "Rest and fluids", "Return if fever persists",
                "4", "ST1", "2026-11-30", "2026-12-31",
                "5", "Patient prefers French", "Call back after 14:00", ".",
                "0"), "--today", "2026-11-30", "--db", db.toString());

        assertEquals(0, first.status());
        first.at("Current user: Admin Staff (admin), ADMINISTRATIVE_STAFF (demo account selector, no password)");
        first.at("14 slots imported");
        first.at("Appointment confirmed. Number: A00001");
        first.at("Account atremblay created for Am");
        first.at("Appointments of PT1 today:");
        first.at("Arrival registered for A00001 at 09:05");
        first.at("Now working as Am");
        int menu = first.at("8. Start or resume a consultation");
        assertTrue(first.out().indexOf("5. Book an appointment", menu) < 0, "a professional is not shown staff options");
        first.at("Clinical record CR1: PT1 Emilie Lavoie, born 1999-01-01");
        first.at("Observations saved.");
        first.at("Diagnosis saved: J06.9 Acute upper respiratory infection");
        first.at("Recommendations saved.");
        first.at("Follow-up requested: Family medicine consultation, 2026-11-30 to 2026-12-31, status REQUESTED");
        first.at("Consultation completed; appointment A00001 is COMPLETED.");

        // stored after the first run
        assertEquals("COMPLETED|Patient prefers French\nCall back after 14:00|2026-11-30T09:05:00",
                TestApp.rows(db, "SELECT status || '|' || additional_notes || '|' || arrival_time FROM appointments "
                        + "WHERE appointment_number = 'A00001'").get(0));
        assertEquals("Cough for three days\nNo fever|Rest and fluids|Return if fever persists|09:05|09:05",
                TestApp.rows(db, "SELECT observations || '|' || treatment_recommendations || '|' || follow_up_requirements "
                        + "|| '|' || start_time || '|' || end_time FROM consultations").get(0));
        assertEquals(1, TestApp.count(db, "SELECT COUNT(*) FROM diagnoses"));
        assertEquals(1, TestApp.count(db, "SELECT COUNT(*) FROM appointments WHERE follow_up_of_consultation_id IS NOT NULL"));

        // restart as the professional: everything is back, and it cannot be completed twice
        Run second = run(List.of("9", "A00001", "8", "A00001", "0"),
                "--db", db.toString(), "--user", "atremblay", "--today", "2026-11-30");
        assertEquals(0, second.status());
        second.at("Database " + db + " loaded.");
        second.at("Appointment A00001: 2026-11-30 09:00-09:30, Family medicine consultation, COMPLETED (arrived 09:05)");
        second.at("Observations: Cough for three days");
        second.at("J06.9 Acute upper respiratory infection");
        second.at("Treatment recommendations: Rest and fluids");
        second.at("Follow-up requested: Family medicine consultation, 2026-11-30 to 2026-12-31 (REQUESTED)");
        second.at("Additional notes: Patient prefers French");
        second.at("Call back after 14:00");
        second.at("Error: the consultation for appointment A00001 is already completed");

        // the staff account cannot read it, even by choosing the hidden option
        Run third = run(List.of("9", "A00001", "10", "nobody", "0"), "--today", "2026-11-30", "--db", db.toString());
        assertEquals(0, third.status());
        third.at("Error: access denied: only the healthcare professional of appointment A00001");
        assertFalse(third.out().contains("Cough") || third.out().contains("Patient prefers French")
                || third.out().contains("J06.9"), third.out());
        third.at("Error: no user account nobody");

        assertEquals(List.of("import availability", "search patients", "book appointment", "create user account",
                        "search patients", "register arrival", "open clinical record", "request follow-up appointment",
                        "record consultation", "open clinical record", "access denied"),
                TestApp.rows(db, "SELECT action FROM activity_log_entries ORDER BY id"));
        assertEquals(0, TestApp.count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
    }

    @Test
    void unknownUserCannotStartTheProgram() {
        Run r = run(List.of("0"), "--user", "nobody", "--db", db.toString());
        assertEquals(1, r.status());
        r.at("no user account nobody");
        assertFalse(r.out().contains("Current user"));
        Run missing = run(List.of("0"), "--db", db.toString(), "--user");
        assertEquals(2, missing.status());
        missing.at("--user needs a value");
    }
}
