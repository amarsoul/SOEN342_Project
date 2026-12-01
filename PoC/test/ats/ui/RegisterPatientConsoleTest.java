package ats.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Task 10: menu option 19 "Register a new patient", driven through Menu.launch (as java -jar) with scripted
// keyboard input on a temporary database, with restarts. Synthetic data only.
class RegisterPatientConsoleTest {

    @TempDir
    Path dir;

    private Path dbFile;
    private InputStream originalIn;
    private PrintStream originalOut;

    private record Run(int status, String out) {
        int at(String text) {
            int i = out.indexOf(text);
            assertTrue(i >= 0, "output should contain \"" + text + "\":\n" + out);
            return i;
        }

        String lineWith(String text) {
            int i = at(text);
            int start = out.lastIndexOf('\n', i) + 1;
            int end = out.indexOf('\n', i);
            return out.substring(start, end < 0 ? out.length() : end);
        }
    }

    @BeforeEach
    void keepStreams() {
        dbFile = dir.resolve("ats.db");
        originalIn = System.in;
        originalOut = System.out;
    }

    @AfterEach
    void restoreStreams() {
        System.setIn(originalIn);
        System.setOut(originalOut);
        TestApp.assertIntegrity(dbFile);
    }

    private Run run(String input, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        int status;
        try {
            status = Menu.launch(args);
        } finally {
            System.setOut(originalOut);
            System.setIn(originalIn);
        }
        return new Run(status, out.toString(StandardCharsets.UTF_8));
    }

    private static String lines(String... lines) {
        return String.join("\n", lines) + "\n";
    }

    private String[] args(String... more) {
        String[] base = {"--today", "2026-11-17", "--db", dbFile.toString()};
        String[] r = new String[base.length + more.length];
        System.arraycopy(base, 0, r, 0, base.length);
        System.arraycopy(more, 0, r, base.length, more.length);
        return r;
    }

    @Test
    void staffRegisterAPatientWithAnAccountThenBookAfterARestart() {
        Run first = run(lines(
                "1", TestApp.SAMPLE_CSV.toString(),
                "19", "  Jeanne ", "Martel", "1990-05-14", "438-555-0177", "12 Rue Fictive, Montreal", "MARJ90051401", "jmartel",
                "0"), args());

        assertEquals(0, first.status());
        first.at("18. Export appointments to iCalendar (.ics)\n19. Register a new patient\n0. Exit");
        first.at("Register a new patient (press Enter to skip an optional field)");
        String summary = first.lineWith("Patient PT4 Jeanne Martel registered (born 1990-05-14). Clinical record CR4 opened.");
        assertTrue(summary.contains("Health insurance number recorded (**********01)."), summary);
        assertTrue(summary.contains("Patient account jmartel created (demo account selector, no password)."), summary);
        assertFalse(summary.contains("MARJ90051401"), "the success message does not show the full insurance number");
        first.at("Patient id: PT4   Clinical record: CR4");
        first.at("Start the program with --user jmartel or use option 10");
        assertEquals(List.of("PT4|Jeanne|Martel|CR4|jmartel|PATIENT"), TestApp.rows(dbFile, "SELECT p.patient_code, "
                + "p.first_name, p.last_name, r.record_number, u.username, u.role FROM patients p "
                + "JOIN clinical_records r ON r.patient_id = p.id JOIN user_accounts u ON u.patient_id = p.id"));

        // restart: the patient is found and booked through UC1 (option 5)
        Run second = run(lines(
                "5", "Martel", "ST1", "2026-11-30", "2026-11-30", "S0010", "y",
                "0"), args());
        assertEquals(0, second.status());
        second.at("  PT4  Jeanne Martel  (born 1990-05-14, tel. 438-555-0177");
        second.at("Booking for PT4  Jeanne Martel");
        second.at("Appointment confirmed. Number: A00001");
        assertEquals(List.of("A00001|CONFIRMED|PT4"), TestApp.rows(dbFile, "SELECT a.appointment_number, a.status, "
                + "p.patient_code FROM appointments a JOIN patients p ON p.id = a.patient_id"));

        // restart as the new patient (demo account selector): option 19 is neither shown nor allowed
        Run third = run(lines("19", "0"), args("--user", "jmartel"));
        assertEquals(0, third.status());
        third.at("Current user: Jeanne Martel (jmartel), PATIENT (demo account selector, no password)");
        assertFalse(third.out().contains("19. Register a new patient"));
        third.at("Error: access denied: only administrative staff can register patients");
        assertFalse(third.out().contains("First name:"), "nothing is asked before the role is checked");
        assertEquals(4, TestApp.count(dbFile, "SELECT COUNT(*) FROM patients"));
    }

    @Test
    void aProfessionalIsRefusedAndAPatientWithoutAccountIsRegistered() {
        Run r = run(lines(
                "1", TestApp.SAMPLE_CSV.toString(),
                "7", "HP1", "atremblay",
                "19", "Paul", "Ouellet", "1985-02-03", "", "", "", "",
                "10", "atremblay",
                "19",
                "0"), args());

        assertEquals(0, r.status());
        String summary = r.lineWith("Patient PT4 Paul Ouellet registered (born 1985-02-03). Clinical record CR4 opened.");
        assertTrue(summary.endsWith("No health insurance number recorded. No patient account was created."), summary);
        assertFalse(r.out().contains("to work as this patient"), "no account, no hint");
        int switched = r.at("Now working as");
        assertFalse(r.out().substring(switched).contains("19. Register a new patient"));
        assertTrue(r.at("Error: access denied: only administrative staff can register patients") > switched);
        assertEquals(List.of("PT4|null|null|null"), TestApp.rows(dbFile,
                "SELECT patient_code, phone, address, insurance_number FROM patients WHERE patient_code = 'PT4'"));
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM user_accounts WHERE role = 'PATIENT'"));
    }

    @Test
    void invalidInputIsReportedAndTheMenuContinues() {
        Run r = run(lines(
                "19", "Jeanne", "Martel", "1990-13-01",
                "19", "Jeanne", "Martel", "2026-11-18", "", "", "", "",
                "19", "", "Martel", "1990-05-14", "", "", "", "",
                "19", "Jeanne", "Martel", "1990-05-14", "", "", "LAVE99010101", "",
                "19", "Jeanne", "Martel", "1990-05-14", "", "", "", "ADMIN",
                "0"), args());

        assertEquals(0, r.status());
        r.at("Error: the date must look like 2026-11-30");
        r.at("Error: the date of birth 2026-11-18 is in the future");
        r.at("Error: the first name is required");
        r.at("Error: the health insurance number is already registered for patient PT1");
        r.at("Error: the username ADMIN is already used");
        assertEquals(3, TestApp.count(dbFile, "SELECT COUNT(*) FROM patients"));
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM activity_log_entries WHERE action = 'register patient'"));
    }

    @Test
    void endOfInputDuringRegistrationSavesNothing() {
        Run r = run(lines("19", "Jeanne", "Martel"), args());
        assertEquals(0, r.status());
        r.at("Date of birth (YYYY-MM-DD): ");
        assertFalse(r.out().contains("Error: invalid input"));
        assertEquals(3, TestApp.count(dbFile, "SELECT COUNT(*) FROM patients"));
        assertEquals(3, TestApp.count(dbFile, "SELECT COUNT(*) FROM clinical_records"));
    }
}
