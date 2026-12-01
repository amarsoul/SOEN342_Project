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

// Task 11: menu option 20 "Request an appointment" and option 13 for a request that reserved its slot,
// driven through Menu.launch (as java -jar) with scripted keyboard input on a temporary database, with
// restarts. Today is 2026-11-17; the sample CSV gives Dr. Tremblay (ST1) S0009 09:00 and S0010 09:30 on
// 2026-11-30. Synthetic data only.
class RequestAppointmentConsoleTest {

    private static final String SUBMITTED = "Appointment request submitted. Status: REQUESTED. Awaiting administrative "
            + "confirmation.";
    private static final String APPOINTMENTS = "SELECT COALESCE(a.appointment_number, '-') || '|' || a.status || '|' "
            + "|| p.patient_code || '|' || COALESCE(t.slot_code, '-') || '|' || u.username FROM appointments a "
            + "JOIN patients p ON p.id = a.patient_id JOIN user_accounts u ON u.id = a.booked_by_user_id "
            + "LEFT JOIN time_slots t ON t.id = a.time_slot_id ORDER BY a.id";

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
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
        assertEquals(List.of("ok"), TestApp.rows(dbFile, "PRAGMA integrity_check"));
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED' "
                + "AND (time_slot_id IS NULL OR appointment_number IS NOT NULL)"), "a request without its slot");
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

    // as staff: import the sample, register PT4 Jeanne Martel with the demo account jmartel
    private void registerJeanne() {
        Run r = run(lines(
                "1", TestApp.SAMPLE_CSV.toString(),
                "19", "Jeanne", "Martel", "1990-05-14", "438-555-0177", "", "", "jmartel",
                "0"), args());
        r.at("Patient PT4 Jeanne Martel registered");
    }

    @Test
    void patientRequestsThenStaffGoBackConfirmRequestForAPatientAndReject() {
        registerJeanne();

        // the patient (demo account selector) requests for itself: no patient id is asked
        Run patient = run(lines(
                "20", "ST1", "2026-11-30", "2026-11-30", "S0010", "y",
                "0"), args("--user", "jmartel"));
        assertEquals(0, patient.status());
        patient.at("Current user: Jeanne Martel (jmartel), PATIENT (demo account selector, no password)");
        patient.at("16. Waiting list (my requests)\n20. Request an appointment\n0. Exit");
        assertFalse(patient.out().contains("5. Book an appointment"));
        assertFalse(patient.out().contains("Search patient"), "a patient is not asked to search patients");
        assertFalse(patient.out().contains("Patient id"));
        patient.at("Appointment request for PT4  Jeanne Martel");
        patient.at("  S0009  2026-11-30 09:00-09:30  Dr. Amélie Tremblay");
        patient.at("  S0010  2026-11-30 09:30-10:00  Dr. Amélie Tremblay");
        patient.at("Submit this request (y/n)");
        int done = patient.at(SUBMITTED + "\n  Date and time: 2026-11-30 09:30-10:00\n  Service: Family medicine "
                + "consultation\n  Professional: Dr. Amélie Tremblay\n  Location: Main Clinic");
        assertFalse(patient.out().substring(done).contains("A0000"), "no appointment number is shown");
        assertEquals(List.of("-|REQUESTED|PT4|S0010|jmartel"), TestApp.rows(dbFile, APPOINTMENTS));

        // staff (restart): option 13 shows the reserved slot; Back keeps it
        Run back = run(lines("13", "1", "0", "0"), args());
        back.at("1. PT4 Jeanne Martel, ST1 Family medicine consultation, preferred 2026-11-30 to 2026-11-30");
        back.at("reserved slot S0010 2026-11-30 09:30-10:00 with Amélie Tremblay");
        back.at("Reserved slot: S0010 2026-11-30 09:30-10:00 with Dr. Amélie Tremblay (Main Clinic)");
        back.at("C = confirm the reserved slot, R = reject, 0 = back (the request stays pending)");
        assertFalse(back.out().contains("C = confirm with a time slot"), "no new slot search is offered");
        back.at("Nothing was changed; the request is still pending and its slot stays reserved.");
        assertEquals(List.of("-|REQUESTED|PT4|S0010|jmartel"), TestApp.rows(dbFile, APPOINTMENTS));

        // a refused confirmation and an unknown answer change nothing either; then the slot is confirmed
        Run confirm = run(lines(
                "13", "1", "C", "n",
                "13", "1", "X",
                "13", "1", "c", "y",
                "13",
                "0"), args());
        assertEquals(2, confirm.out().split("Nothing was changed; the request is still pending", -1).length - 1);
        int confirmed = confirm.at("Appointment A00001 confirmed (the reserved slot was kept).");
        assertTrue(confirm.out().indexOf("No pending appointment requests.") > confirmed);
        assertEquals(List.of("A00001|CONFIRMED|PT4|S0010|jmartel"), TestApp.rows(dbFile, APPOINTMENTS));

        // staff request for a patient (search first), then reject it; the slot is booked with UC1 afterwards
        Run staff = run(lines(
                "20", "Lavoie", "ST1", "2026-11-30", "2026-11-30", "S0010", "S0009", "y",
                "13", "1", "R", "y",
                "5", "Cote", "ST1", "2026-11-30", "2026-11-30", "S0009", "y",
                "0"), args());
        staff.at("16. Waiting list and telephone offers\n20. Request an appointment\n17. Resources");
        staff.at("Appointment request for PT1  Emilie Lavoie");
        staff.at("Error: slot S0010 is not in the proposed list for 2026-11-30 to 2026-11-30");
        staff.at(SUBMITTED + "\n  Date and time: 2026-11-30 09:00-09:30");
        staff.at("The request for Emilie Lavoie (Family medicine consultation) is CANCELLED. Slot S0009 is free again.");
        staff.at("Appointment confirmed. Number: A00002");
        assertEquals(List.of("A00001|CONFIRMED|PT4|S0010|jmartel", "-|CANCELLED|PT1|-|admin",
                "A00002|CONFIRMED|PT2|S0009|admin"), TestApp.rows(dbFile, APPOINTMENTS));
    }

    @Test
    void professionalHasNoOptionTwentyAndIsRefused() {
        Run r = run(lines(
                "1", TestApp.SAMPLE_CSV.toString(),
                "7", "HP1", "atremblay",
                "10", "atremblay",
                "20",
                "0"), args());
        assertEquals(0, r.status());
        int switched = r.at("Now working as");
        assertFalse(r.out().substring(switched).contains("20. Request an appointment"));
        int refused = r.at("Error: access denied: a HEALTHCARE_PROFESSIONAL account cannot request appointments");
        assertFalse(r.out().substring(switched, refused).contains("Service type id"), "nothing is asked first");
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void noSlotLetsThePatientChooseTheWaitingListAndEndOfInputSavesNothing() {
        registerJeanne();
        Run r = run(lines(
                "20", "ST1", "2026-12-10", "2026-12-12", "n",
                "20", "ST1", "2026-12-10", "2026-12-12", "W", "Earlier if possible", "",
                "20", "ST1", "2026-12-12", "2026-12-10",
                "20", "ST1", "2026-11-30", "2026-11-30", "S0009", "n",
                "20", "ST1", "2026-11-30", "2026-11-30", "S0009"), args("--user", "jmartel"));
        assertEquals(0, r.status());
        r.at("No slots available for this service and dates.");
        r.at("W = ask for a place on the waiting list, n = cancel the request");
        assertFalse(r.out().contains("Priority (URGENT, HIGH, ROUTINE)"), "a patient does not choose the priority");
        r.at("Placed on the waiting list; no appointment was requested.");
        r.at("Error: the from date is after the to date");
        assertEquals(2, r.out().split("Request cancelled; nothing was saved.", -1).length - 1);
        assertEquals(List.of("PT4|ROUTINE|WAITING|jmartel"), TestApp.rows(dbFile, "SELECT p.patient_code || '|' "
                + "|| w.priority || '|' || w.status || '|' || u.username FROM waiting_list_entries w "
                + "JOIN patients p ON p.id = w.patient_id JOIN user_accounts u ON u.id = w.added_by_user_id"));
        // the input ended while the slot was selected: nothing was stored
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM appointments"));
        Run again = run(lines("20", "ST1", "2026-11-30", "2026-11-30", "S0009", "y", "0"), args("--user", "jmartel"));
        again.at(SUBMITTED);
    }
}
