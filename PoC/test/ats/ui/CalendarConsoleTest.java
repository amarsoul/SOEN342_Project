package ats.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.SystemDate;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// iCal export end to end: the real program (Menu.launch) with scripted keyboard input on a temporary
// database. Run 1: import, make availability, book for three patients with three professionals, an
// internal referral (UC3, by Dr. Tremblay) and an external one (recorded by staff), referral bookings,
// one cancellation. Run 2 (restart): option 18 exports a professional's, a patient's, the INTERNAL and
// the EXTERNAL calendars, refuses an unknown patient, asks before replacing a file. The files are
// checked (structure, counts, no cancelled appointment, no confidential data) and the database file is
// byte for byte unchanged by the exports. Run 3: a professional account cannot export.
class CalendarConsoleTest {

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

    private byte[] digest() {
        try {
            return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(db));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // the appointment numbers of a calendar, after checking its structure
    private static List<String> events(Path file) {
        String text = read(file);
        assertTrue(text.startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//SOEN342//Appointment Tracking System//EN\r\n"));
        assertTrue(text.endsWith("END:VCALENDAR\r\n"));
        String unfolded = text.replace("\r\n ", "");
        List<String> numbers = new ArrayList<>();
        Matcher m = Pattern.compile("BEGIN:VEVENT\r\nUID:appointment-\\d+@ats\\.soen342\r\nDTSTAMP:\\d{8}T\\d{6}Z\r\n"
                + "DTSTART:(\\d{8}T\\d{6}Z)\r\nDTEND:(\\d{8}T\\d{6}Z)\r\nSUMMARY:Booked appointment\r\n"
                + "DESCRIPTION:Appointment (A\\d{5})[^\r]*\r\nLOCATION:Main Clinic\r\nEND:VEVENT\r\n").matcher(unfolded);
        int end = 0;
        while (m.find()) {
            assertTrue(m.group(1).compareTo(m.group(2)) < 0, "DTSTART before DTEND");
            numbers.add(m.group(3));
            end++;
        }
        assertEquals(end, unfolded.split("BEGIN:VEVENT", -1).length - 1, "every event has the expected properties");
        return numbers;
    }

    @Test
    void staffExportTheFourKindsOfCalendarsAfterARestart() {
        String[] args = {"--today", "2026-11-30", "--db", db.toString()};

        // run 1: the data
        Run first = run(List.of(
                "1", TestApp.SAMPLE_CSV.toString(),
                "7", "HP1", "atremblay",
                "4", "HP2", "Main Clinic", "2026-12-02", "2026-12-02", "D", "10:00", "12:00", "60", "y",
                "5", "Lavoie", "ST1", "2026-11-30", "2026-11-30", "S0009", "y",
                "10", "atremblay",
                "11", "Cote", "1", "Cardiology", "3", "CLINICAL_REASON_SECRET_VALUE", "high", "4",
                "10", "admin",
                "12", "Girard", "QC-12345", "Louise", "Bergeron", "200 Rue Principale, Laval", "Cardiology", "",
                "EXTERNAL_REASON_SECRET_VALUE", "URGENT", "2026-11-20",
                "5", "Cote", "ST2", "2026-12-01", "2026-12-01", "S0011", "y",
                "5", "Girard", "ST2", "2026-12-02", "2026-12-02", "S0015", "y",
                "5", "Cote", "ST1", "2026-11-30", "2026-11-30", "S0010", "y",
                "5", "Girard", "ST3", "2026-12-01", "2026-12-01", "S0012", "y",
                "15", "Cote", "A00004", "C", "y",
                "0"), args);
        assertEquals(0, first.status());
        first.at("Referral R1 issued (OPEN)");
        first.at("External referral R2 recorded (OPEN)");
        first.at("Appointment confirmed. Number: A00005");
        first.at("Appointment A00004 is CANCELLED.");
        assertFalse(first.out().contains("Error:"), first.out());

        // run 2: restart, then option 18
        Path out = dir.resolve("exports");
        String hp1 = out.resolve("tremblay.ics").toString();
        String hp2 = out.resolve("bouchard.ics").toString();
        String patient = out.resolve("patient.ics").toString();
        String internal = out.resolve("internal.ics").toString();
        String external = out.resolve("external.ics").toString();
        byte[] before = digest();
        Run second = run(List.of(
                "18", "1", "HP1", "", hp1,
                "18", "1", "HP2", "", hp2,
                "18", "2", "PT3", "2026-11-30", patient,
                "18", "3", "INTERNAL", "", internal,
                "18", "3", "external", "", external,
                "18", "2", "PT99", "", out.resolve("unknown.ics").toString(),
                "18", "1", "HP2", "", hp1, "n",
                "18", "1", "HP1", "2026-12-01", hp1, "y",
                "18", "0",
                "0"), args);
        assertEquals(0, second.status());
        second.at("18. Export appointments to iCalendar (.ics)");
        second.at("Export appointments to iCalendar\n  1. By healthcare professional\n  2. By patient\n  3. By referral type\n"
                + "  0. Cancel");
        second.at("Exported 1 appointment for professional HP1 from 2026-11-30.\nCalendar file: " + hp1);
        second.at("Exported 2 appointments for professional HP2 from 2026-11-30.\nCalendar file: " + hp2);
        second.at("Exported 2 appointments for patient PT3 from 2026-11-30.\nCalendar file: " + patient);
        second.at("Exported 1 appointment for INTERNAL referrals from 2026-11-30.\nCalendar file: " + internal);
        second.at("Exported 1 appointment for EXTERNAL referrals from 2026-11-30.\nCalendar file: " + external);
        second.at("Error: no patient with id PT99");
        second.at("Nothing was exported; the existing file was kept.");
        second.at("No booked appointment matches professional HP1 from 2026-12-01; the calendar has no event.\n"
                + "Calendar file: " + hp1);
        second.at("Nothing was exported.");
        assertFalse(Files.exists(out.resolve("unknown.ics")));
        assertArrayEquals(before, digest(), "the exports did not change the database file");

        // the files: counts, order, cancelled A00004 absent, no confidential data
        assertEquals(List.of(), events(Path.of(hp1)), "replaced by the export from 2026-12-01 (A00001 is on 11-30)");
        assertEquals(List.of("A00002", "A00003"), events(Path.of(hp2)));
        assertEquals(List.of("A00005", "A00003"), events(Path.of(patient)), "Girard: 2026-12-01 11:00, then 2026-12-02");
        assertEquals(List.of("A00002"), events(Path.of(internal)));
        assertEquals(List.of("A00003"), events(Path.of(external)));
        for (String f : List.of(hp1, hp2, patient, internal, external)) {
            String text = read(Path.of(f)).replace("\r\n ", "");
            assertFalse(text.contains("A00004"), "cancelled");
            for (String secret : List.of("Emilie", "Lavoie", "Olivier", "Cote", "Thomas", "Girard", "LAVE99010101",
                    "COTO85061502", "GIRT92082403", "514-555", "CLINICAL_REASON_SECRET_VALUE",
                    "EXTERNAL_REASON_SECRET_VALUE", "PT1", "PT2", "PT3", "1999-01-01", "1985-06-15")) {
                assertFalse(text.contains(secret), secret + " in " + f + ":\n" + text);
            }
        }

        // run 3: a professional account cannot export (the option is not shown, and Console refuses it)
        Run third = run(List.of("18", "1", "HP1", "", out.resolve("denied.ics").toString(), "0"),
                "--today", "2026-11-30", "--db", db.toString(), "--user", "atremblay");
        assertFalse(third.out().contains("18. Export appointments"));
        third.at("Error: access denied: only administrative staff can export appointments to a calendar");
        assertFalse(Files.exists(out.resolve("denied.ics")));
    }
}
