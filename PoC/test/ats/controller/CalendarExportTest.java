package ats.controller;

import static ats.controller.Agenda.numbers;
import static ats.controller.Agenda.read;
import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.calendar.IcsCalendarGateway;
import ats.calendar.IcsWriter;
import ats.domain.CalendarExportSelection;
import ats.domain.DomainException;
import ats.domain.ReferralType;
import ats.domain.SystemDate;
import ats.persistence.Seeder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// iCal export (p03.iter3.pdf, iCal Integration) through Console.exportCalendar on real files: the three
// selections, the start date (SystemDate.today() by default), the booked statuses, the stored state
// (changes made by another program are exported), confidentiality, roles, and no change to the database.
class CalendarExportTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Agenda.open(file);
        fixedClock(app);
    }

    // DTSTAMP is the real export instant (Instant.now() in the program); these tests inject a fixed
    // instant, 2026-11-30 09:05 in Toronto, so the expected files are exact and repeatable
    static final Instant STAMP = Instant.parse("2026-11-30T14:05:00Z");

    private static void fixedClock(TestApp app) {
        app.console.setCalendarGateway(new IcsCalendarGateway(new IcsWriter(IcsCalendarGateway.CLINIC_ZONE), () -> STAMP));
    }

    @AfterEach
    void stop() {
        app.close();
        SystemDate.setToday(Clinic.NOV_30);
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    private Path export(CalendarExportSelection selection, LocalDate from, String name) {
        Path out = tmp.resolve("out").resolve(name);
        Console.CalendarExport result = app.console.exportCalendar(selection, from, out.toString(), false);
        assertEquals(out, result.file());
        assertEquals(numbers(out).size(), result.exported());
        return out;
    }

    private Path export(CalendarExportSelection selection, String name) {
        return export(selection, null, name);
    }

    private byte[] digest() {
        try {
            return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void eachSelectionExportsOnlyItsBookedAppointmentsInOrder() {
        assertEquals(List.of("A00001", "A00005"), numbers(export(CalendarExportSelection.byProfessional("HP1"), "hp1.ics")));
        assertEquals(List.of("A00003", "A00004"), numbers(export(CalendarExportSelection.byProfessional("HP2"), "hp2.ics")));
        assertEquals(List.of("A00002"), numbers(export(CalendarExportSelection.byProfessional("hp3"), "hp3.ics")),
                "the id is not case sensitive");
        assertEquals(List.of("A00001", "A00003"), numbers(export(CalendarExportSelection.byPatient("PT1"), "pt1.ics")));
        assertEquals(List.of("A00002", "A00004"), numbers(export(CalendarExportSelection.byPatient("PT2"), "pt2.ics")));
        assertEquals(List.of("A00005"), numbers(export(CalendarExportSelection.byPatient("PT3"), "pt3.ics")),
                "the cancelled A00006 is left out");
        assertEquals(List.of("A00003"), numbers(export(CalendarExportSelection.byReferralType(ReferralType.INTERNAL),
                "internal.ics")), "R1 was issued by Dr. Tremblay");
        assertEquals(List.of("A00004"), numbers(export(CalendarExportSelection.byReferralType(ReferralType.EXTERNAL),
                "external.ics")), "R2 was issued by the external physician Louise Bergeron");
        // HP4 (no slot) and an export after the last appointment: a valid calendar with no event
        Path none = export(CalendarExportSelection.byProfessional("HP4"), "hp4.ics");
        assertEquals(List.of(), numbers(none));
        assertTrue(read(none).startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n") && read(none).endsWith("END:VCALENDAR\r\n"));
    }

    @Test
    void theEventsHaveUtcTimesAndOnlySafeText() {
        String text = read(export(CalendarExportSelection.byProfessional("HP1"), "hp1.ics")).replace("\r\n ", "");
        assertTrue(text.contains("BEGIN:VEVENT\r\nUID:appointment-1@ats.soen342\r\nDTSTAMP:20261130T140500Z\r\n"
                + "DTSTART:20261130T140000Z\r\nDTEND:20261130T143000Z\r\nSUMMARY:Booked appointment\r\n"
                + "DESCRIPTION:Appointment A00001\\nService: Family medicine consultation\\nWith: Dr. Amélie Tremblay\r\n"
                + "LOCATION:Main Clinic\r\nEND:VEVENT\r\n"), text);
        assertTrue(text.contains("UID:appointment-6@ats.soen342\r\n"));
        assertTrue(text.contains("DTSTART:20261203T140000Z\r\nDTEND:20261203T143000Z\r\n"));
    }

    @Test
    void invalidSelectionsAreRefusedAndNoFileIsWritten() {
        Path out = tmp.resolve("out/refused.ics");
        String path = out.toString();
        assertEquals("no healthcare professional with id HP99", message(() ->
                app.console.exportCalendar(CalendarExportSelection.byProfessional("HP99"), null, path, false)));
        assertEquals("EP1 is an external physician; only the calendar of a clinic professional can be exported",
                message(() -> app.console.exportCalendar(CalendarExportSelection.byProfessional("EP1"), null, path, false)));
        assertEquals("QC-12345 is an external physician; only the calendar of a clinic professional can be exported",
                message(() -> app.console.exportCalendar(CalendarExportSelection.byProfessional("QC-12345"), null, path,
                        false)));
        assertEquals("no patient with id PT99", message(() ->
                app.console.exportCalendar(CalendarExportSelection.byPatient("PT99"), null, path, false)));
        assertEquals("give the professional id (for example HP1)", message(() -> CalendarExportSelection.byProfessional(" ")));
        assertEquals("give the patient id (for example PT1)", message(() -> CalendarExportSelection.byPatient(null)));
        assertEquals("give the referral type: INTERNAL or EXTERNAL", message(() -> CalendarExportSelection.byReferralType(null)));
        assertEquals("the referral type must be INTERNAL (issued by a clinic professional) or EXTERNAL (issued by an "
                + "external physician), not specialist", message(() -> ReferralType.parse("specialist")));
        assertEquals(ReferralType.EXTERNAL, ReferralType.parse(" external "));
        assertEquals("choose a professional, a patient or a referral type",
                message(() -> app.console.exportCalendar(null, null, path, false)));
        assertFalse(Files.exists(out));
    }

    @Test
    void theStartDateIsTodayUnlessOneIsGiven() {
        CalendarExportSelection hp1 = CalendarExportSelection.byProfessional("HP1");
        Console.CalendarExport result = app.console.exportCalendar(hp1, null, tmp.resolve("a.ics").toString(), false);
        assertEquals(Clinic.NOV_30, result.fromDate(), "SystemDate.today()");
        assertEquals(List.of("A00001", "A00005"), numbers(result.file()));

        SystemDate.setToday(Agenda.DEC_1);   // as with --today 2026-12-01
        result = app.console.exportCalendar(hp1, null, tmp.resolve("b.ics").toString(), false);
        assertEquals(Agenda.DEC_1, result.fromDate());
        assertEquals(List.of("A00005"), numbers(result.file()), "the appointment of 2026-11-30 is before today");
        assertEquals(List.of("A00001", "A00005"), numbers(export(hp1, Clinic.NOV_30, "c.ics")), "an earlier date");
        assertEquals(List.of("A00005"), numbers(export(hp1, Agenda.DEC_3, "d.ics")), "on the start date is included");
        assertEquals(List.of(), numbers(export(hp1, Agenda.DEC_4, "e.ics")), "a later date");
    }

    // --today (SystemDate) chooses the default start date only; with the program's own gateway the stamp
    // is the real export instant, also on a computer set to UTC, and the appointment times stay Toronto
    @Test
    void theTodayOverrideSetsTheDefaultStartDateButNotTheStamp() throws IOException {
        TimeZone host = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            app.console.setCalendarGateway(new IcsCalendarGateway());
            SystemDate.setToday(Agenda.DEC_1);   // as with --today 2026-12-01
            Instant before = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            Console.CalendarExport result = app.console.exportCalendar(CalendarExportSelection.byProfessional("HP1"), null,
                    tmp.resolve("utc.ics").toString(), false);
            Instant after = Instant.now();
            assertEquals(Agenda.DEC_1, result.fromDate());
            assertEquals(List.of("A00005"), numbers(result.file()), "A00001 (2026-11-30) is before --today");
            String text = read(result.file());
            Matcher stamp = Pattern.compile("\r\nDTSTAMP:(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})Z\r\n").matcher(text);
            assertTrue(stamp.find(), text);
            Instant stamped = Instant.parse(stamp.group(1) + "-" + stamp.group(2) + "-" + stamp.group(3) + "T"
                    + stamp.group(4) + ":" + stamp.group(5) + ":" + stamp.group(6) + "Z");
            assertFalse(stamped.isBefore(before) || stamped.isAfter(after), stamped + " not in [" + before + ", " + after + "]");
            assertTrue(text.contains("\r\nDTSTART:20261203T140000Z\r\nDTEND:20261203T143000Z\r\n"), "09:00 EST");
        } finally {
            TimeZone.setDefault(host);
        }
    }

    @Test
    void theOrderIsDateStartTimeThenNumberAndRepeatedExportsAreIdentical() throws IOException {
        // PT3 also books Sophie Gagnon on 2026-12-03 at 09:00, the same date and time as A00005
        assertEquals("A00007", app.book("PT3", "ST3", Agenda.DEC_3, Agenda.DEC_3, "S0020"));
        Path first = export(CalendarExportSelection.byPatient("PT3"), "first.ics");
        assertEquals(List.of("A00005", "A00007"), numbers(first));
        Path second = export(CalendarExportSelection.byPatient("PT3"), "second.ics");
        assertArrayEquals(Files.readAllBytes(first), Files.readAllBytes(second), "same events, same UIDs, same order");
        app = Ward.restart(app, "admin");
        fixedClock(app);
        Path third = export(CalendarExportSelection.byPatient("PT3"), "third.ics");
        assertArrayEquals(Files.readAllBytes(first), Files.readAllBytes(third), "also after a restart");
    }

    @Test
    void onlyBookedAppointmentsAreExportedWhateverTheirStatus() {
        // COMPLETED (A00001), ARRIVED (A00002) and CONFIRMED (A00005) are booked; the CANCELLED A00006 and
        // PT1's REQUESTED follow-up without a slot are not
        List<String> all = new java.util.ArrayList<>();
        for (String pt : List.of("PT1", "PT2", "PT3")) {
            all.addAll(numbers(export(CalendarExportSelection.byPatient(pt), pt + ".ics")));
        }
        assertEquals(List.of("A00001", "A00003", "A00002", "A00004", "A00005"), all);

        // NO_SHOW (no workflow sets it yet; written here as another program would): still a booked, past
        // appointment that kept its slot, so it is exported (documented rule)
        Clinic.exec(file, "UPDATE appointments SET status = 'NO_SHOW' WHERE appointment_number = 'A00005'");
        assertEquals(List.of("A00005"), numbers(export(CalendarExportSelection.byPatient("PT3"), "noshow.ics")));

        // an unfinished booking (in memory only) is not exported
        app.console.startNewBooking("PT3");
        app.console.specifyService("ST1", Agenda.DEC_3, Agenda.DEC_3);
        app.console.selectTimeSlot("S0019");
        assertEquals(List.of("A00005"), numbers(export(CalendarExportSelection.byPatient("PT3"), "unfinished.ics")));
        app.console.cancelBooking();
    }

    @Test
    void theExportReadsWhatIsStoredNowNotThisProgramsMemory() {
        try (TestApp other = Clinic.open(file)) {
            other.console.cancelAppointment("A00005");                 // cancelled elsewhere
            other.console.startReschedule("A00004");                   // moved elsewhere: 10:00 -> 11:00
            other.console.searchRescheduleSlots(Agenda.DEC_2, Agenda.DEC_2);
            other.console.selectRescheduleSlot("S0017");
            other.console.confirmReschedule();
            other.console.listPendingAppointments();                   // PT1's follow-up confirmed elsewhere
            other.console.selectPendingAppointment(1);
            other.console.searchSlotsForPending();
            other.console.selectSlotForPending("S0021");
            assertTrue(other.console.confirmPendingAppointment().startsWith("Appointment A00007 confirmed."));
        }
        assertEquals("CONFIRMED", app.reg().appointments().find("A00005").getStatus().name(), "this program is stale");

        assertEquals(List.of("A00001"), numbers(export(CalendarExportSelection.byProfessional("HP1"), "hp1.ics")));
        String hp2 = read(export(CalendarExportSelection.byProfessional("HP2"), "hp2.ics"));
        assertTrue(hp2.contains("DTSTART:20261202T160000Z\r\nDTEND:20261202T170000Z"), "A00004 at its new time:\n" + hp2);
        assertEquals(List.of("A00001", "A00003", "A00007"), numbers(export(CalendarExportSelection.byPatient("PT1"),
                "pt1.ics")), "the follow-up confirmed elsewhere is now booked");
        assertEquals(List.of("A00002", "A00007"), numbers(export(CalendarExportSelection.byProfessional("HP3"), "hp3.ics")));
    }

    @Test
    void noConfidentialDataIsExportedInAnyMode() {
        List<CalendarExportSelection> selections = List.of(CalendarExportSelection.byProfessional("HP1"),
                CalendarExportSelection.byProfessional("HP2"), CalendarExportSelection.byProfessional("HP3"),
                CalendarExportSelection.byPatient("PT1"), CalendarExportSelection.byPatient("PT2"),
                CalendarExportSelection.byPatient("PT3"), CalendarExportSelection.byReferralType(ReferralType.INTERNAL),
                CalendarExportSelection.byReferralType(ReferralType.EXTERNAL));
        int i = 0;
        for (CalendarExportSelection s : selections) {
            Path out = export(s, Clinic.NOV_30, "calendar-" + (i++) + ".ics");
            assertFalse(numbers(out).isEmpty(), s + " exports something");
            Agenda.assertNoSecret(out);
        }
        // the professional calendars hold appointments of PT1 (secret name), PT2 and PT3: no first or last name
        String hp1 = read(tmp.resolve("out/calendar-0.ics")).replace("\r\n ", "");
        for (String name : List.of("PATIENT_SECRET_NAME", "PATIENT_SECRET_SURNAME", "Thomas", "Girard")) {
            assertFalse(hp1.contains(name), name);
        }
        assertFalse(read(tmp.resolve("out/calendar-1.ics")).contains("Olivier"));
        assertEquals(List.of("UID:appointment-1@ats.soen342", "UID:appointment-6@ats.soen342"),
                hp1.lines().filter(l -> l.startsWith("UID:")).toList(), "UIDs hold only the database id");
    }

    @Test
    void onlyAdministrativeAccountsMayExport() {
        Path out = tmp.resolve("out/denied.ics");
        CalendarExportSelection hp1 = CalendarExportSelection.byProfessional("HP1");
        app.console.switchUser("atremblay");
        assertEquals("access denied: only administrative staff can export appointments to a calendar",
                message(() -> app.console.exportCalendar(hp1, null, out.toString(), false)));
        assertEquals("access denied: only administrative staff can export appointments to a calendar",
                message(() -> app.console.calendarFileExists(out.toString())));

        Clinic.exec(file, "INSERT INTO user_accounts(username, role, patient_id) SELECT 'pt3', 'PATIENT', id "
                + "FROM patients WHERE patient_code = 'PT3'");
        assertTrue(Seeder.addClinicAdministrator(app.db, "cadmin"));
        app = Ward.restart(app, "pt3");
        assertEquals("access denied: only administrative staff can export appointments to a calendar",
                message(() -> app.console.exportCalendar(CalendarExportSelection.byPatient("PT3"), null, out.toString(),
                        false)));
        assertFalse(Files.exists(out));

        app.console.switchUser("cadmin");   // the clinic administrator is administrative staff too
        assertEquals(List.of("A00001", "A00005"), numbers(export(hp1, "cadmin.ics")));
    }

    @Test
    void anExportChangesNothingInTheDatabase() {
        long logs = app.count("SELECT COUNT(*) FROM activity_log_entries");
        List<String> before = app.rows("SELECT COALESCE(appointment_number, '-') || '|' || status || '|' "
                + "|| COALESCE(time_slot_id, '-') FROM appointments ORDER BY id");
        byte[] digest = digest();
        export(CalendarExportSelection.byProfessional("HP1"), "1.ics");
        export(CalendarExportSelection.byPatient("PT1"), "2.ics");
        export(CalendarExportSelection.byReferralType(ReferralType.INTERNAL), "3.ics");
        export(CalendarExportSelection.byReferralType(ReferralType.EXTERNAL), "4.ics");
        assertThrows(DomainException.class, () -> export(CalendarExportSelection.byPatient("PT99"), "5.ics"));
        assertArrayEquals(digest, digest(), "the database file is byte for byte the same");
        assertEquals(logs, app.count("SELECT COUNT(*) FROM activity_log_entries"));
        assertEquals(before, app.rows("SELECT COALESCE(appointment_number, '-') || '|' || status || '|' "
                + "|| COALESCE(time_slot_id, '-') FROM appointments ORDER BY id"));
        assertEquals("A00007", app.book("PT3", "ST1", Agenda.DEC_3, Agenda.DEC_3, "S0019"), "numbering unchanged");
    }

    @Test
    void theDestinationIsCheckedAndAnExistingFileIsReplacedOnlyWhenConfirmed() throws IOException {
        CalendarExportSelection hp1 = CalendarExportSelection.byProfessional("HP1");
        Path out = tmp.resolve("deep/folders/hp1.ics");
        assertFalse(app.console.calendarFileExists(out.toString()));
        app.console.exportCalendar(hp1, null, out.toString(), false);
        assertTrue(app.console.calendarFileExists(out.toString()));
        Files.writeString(out, "kept");
        assertEquals(out + " already exists; confirm to replace it; no calendar was exported",
                message(() -> app.console.exportCalendar(hp1, null, out.toString(), false)));
        assertEquals("kept", Files.readString(out));
        assertEquals(2, app.console.exportCalendar(hp1, null, out.toString(), true).exported());
        assertTrue(Files.readString(out).startsWith("BEGIN:VCALENDAR"));
        assertEquals("the calendar file must have the .ics extension: hp1.txt; no calendar was exported",
                message(() -> app.console.exportCalendar(hp1, null, tmp.resolve("hp1.txt").toString(), false)));
        assertFalse(app.console.calendarFileExists(tmp.toString()), "a folder is never offered for replacement");
        assertEquals(tmp + " is a folder; give a file name ending in .ics; no calendar was exported",
                message(() -> app.console.exportCalendar(hp1, null, tmp.toString(), false)));
        assertEquals(tmp + " is a folder; give a file name ending in .ics; no calendar was exported",
                message(() -> app.console.exportCalendar(hp1, null, tmp.toString(), true)));
        assertFalse(Files.exists(tmp.resolve("hp1.txt")));
        // the default destination (data/exports/appointments.ics, relative to the working folder) is not
        // written by the tests; only its name is checked
        assertEquals("data/exports/appointments.ics", Console.DEFAULT_CALENDAR_FILE);
    }
}
