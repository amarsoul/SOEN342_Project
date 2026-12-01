package ats.calendar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.domain.CalendarEvent;
import ats.domain.SystemDate;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.AbstractList;
import java.util.List;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// IcsCalendarGateway: writes UTF-8 .ics files safely: parent folders created, only .ics names, never a
// folder, no silent overwrite, explicit overwrite, and a failure leaves an existing file unchanged and no
// temporary file behind.
class IcsCalendarGatewayTest {

    private static final Instant STAMP = Instant.parse("2026-11-30T14:05:00Z");

    @TempDir
    Path dir;

    private final IcsWriter writer = new IcsWriter(ZoneId.of("America/Toronto"));
    private final IcsCalendarGateway gateway = new IcsCalendarGateway(writer, () -> STAMP);

    private static final List<CalendarEvent> EVENTS = List.of(CalendarEvent.bookedAppointment(1, "A00001",
            LocalDate.of(2026, 12, 1), LocalTime.of(10, 0), LocalTime.of(11, 0), "Cardiology consultation",
            "Dr. Marc Bouchard", "Main Clinic"));

    private List<String> leftovers() throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".tmp")).toList();
        }
    }

    @Test
    void aNewFileIsWrittenInUtf8AndItsFoldersAreCreated() throws IOException {
        Path file = dir.resolve("exports/2026/clinic.ics");
        assertFalse(gateway.exists(file));
        gateway.export(EVENTS, file, false);
        assertTrue(gateway.exists(file));
        assertEquals(writer.write(EVENTS, STAMP), Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(".ics", gateway.fileExtension());
        assertEquals(List.of(), leftovers());
    }

    @Test
    void onlyAnIcsFileNameIsAccepted() throws IOException {
        for (String name : List.of("calendar.txt", "calendar", "calendarics", ".ics")) {
            CalendarExportException e = assertThrows(CalendarExportException.class,
                    () -> gateway.export(EVENTS, dir.resolve(name), false));
            assertTrue(e.getMessage().startsWith("the calendar file must have the .ics extension"), e.getMessage());
        }
        gateway.export(EVENTS, dir.resolve("UPPER.ICS"), false);
        assertTrue(Files.exists(dir.resolve("UPPER.ICS")));

        Files.createDirectory(dir.resolve("folder.ics"));
        assertFalse(gateway.exists(dir.resolve("folder.ics")), "a folder is not a calendar to replace");
        assertTrue(assertThrows(CalendarExportException.class, () -> gateway.export(EVENTS, dir.resolve("folder.ics"), true))
                .getMessage().endsWith("folder.ics is a folder; give a file name ending in .ics"));

        Files.writeString(dir.resolve("plain-file"), "x");
        assertTrue(assertThrows(CalendarExportException.class,
                () -> gateway.export(EVENTS, dir.resolve("plain-file/inside.ics"), false)).getMessage()
                .endsWith("plain-file is a file, not a folder"));
        assertEquals(List.of(), leftovers());
    }

    @Test
    void anExistingFileIsReplacedOnlyWhenConfirmed() throws IOException {
        Path file = dir.resolve("appointments.ics");
        Files.writeString(file, "previous calendar");
        CalendarExportException e = assertThrows(CalendarExportException.class, () -> gateway.export(EVENTS, file, false));
        assertTrue(e.getMessage().endsWith("appointments.ics already exists; confirm to replace it"));
        assertEquals("previous calendar", Files.readString(file));

        gateway.export(EVENTS, file, true);
        assertEquals(writer.write(EVENTS, STAMP), Files.readString(file, StandardCharsets.UTF_8));
        assertEquals(List.of(), leftovers());
    }

    @Test
    void aFailedExportLeavesTheExistingFileAndNoTemporaryFile() throws IOException {
        Path file = dir.resolve("appointments.ics");
        Files.writeString(file, "previous calendar");
        // the events fail while the calendar is being made (for example a corrupted value)
        List<CalendarEvent> failing = new AbstractList<>() {
            @Override
            public CalendarEvent get(int i) {
                if (i == 1) {
                    throw new IllegalStateException("simulated failure while serializing");
                }
                return EVENTS.get(0);
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertThrows(IllegalStateException.class, () -> gateway.export(failing, file, true));
        assertEquals("previous calendar", Files.readString(file), "not truncated, not replaced");
        assertFalse(Files.exists(dir.resolve("other.ics")));
        assertThrows(IllegalStateException.class, () -> gateway.export(failing, dir.resolve("other.ics"), false));
        assertFalse(Files.exists(dir.resolve("other.ics")), "no partial new file");
        assertEquals(List.of(), leftovers());
    }

    private static String property(String text, String name) {
        Matcher m = Pattern.compile("\r\n" + name + ":([^\r]*)\r\n").matcher(text);
        assertTrue(m.find(), name + " in\n" + text);
        return m.group(1);
    }

    // DTSTAMP is the real export instant, whatever time zone the computer is set to and whatever date or
    // time --today / SystemDate fix; DTSTART and DTEND stay in the clinic time zone. Each host zone is run
    // twice: with the computer clock, and with SystemDate fixed (as --today 2026-11-30 and a test time do).
    @Test
    void theDefaultGatewayStampsTheRealExportInstantInAnyHostTimeZone() throws IOException {
        TimeZone host = TimeZone.getDefault();
        try {
            for (String zone : List.of("UTC", "America/Toronto")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                for (boolean fixedDate : List.of(false, true)) {
                    SystemDate.setToday(fixedDate ? LocalDate.of(2026, 11, 30) : null);
                    SystemDate.setTime(fixedDate ? LocalTime.of(9, 5) : null);
                    Path file = dir.resolve(zone.replace('/', '-') + "-" + fixedDate + ".ics");
                    Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS);
                    new IcsCalendarGateway().export(EVENTS, file, false);
                    Instant after = Instant.now();
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    Instant stamp = ZonedDateTime.of(LocalDateTime.parse(property(text, "DTSTAMP"),
                            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")), ZoneOffset.UTC).toInstant();
                    String where = zone + (fixedDate ? " with SystemDate fixed" : "");
                    assertFalse(stamp.isBefore(before), where + ": " + stamp + " before " + before);
                    assertFalse(stamp.isAfter(after), where + ": " + stamp + " after " + after);
                    // 2026-12-01 10:00-11:00 in Toronto (EST) whatever the host zone
                    assertEquals("20261201T150000Z", property(text, "DTSTART"), where);
                    assertEquals("20261201T160000Z", property(text, "DTEND"), where);
                }
            }
        } finally {
            TimeZone.setDefault(host);
            SystemDate.setTime(null);
            SystemDate.setToday(LocalDate.of(2026, 11, 30));
        }
    }

    // an injected clock gives an exact, repeatable DTSTAMP (this is how the export tests are made
    // deterministic), independent of the host time zone
    @Test
    void anInjectedClockGivesAnExactDtstamp() throws IOException {
        TimeZone host = TimeZone.getDefault();
        try {
            for (String zone : List.of("UTC", "America/Toronto", "Asia/Tokyo")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                Path file = dir.resolve("fixed-" + zone.replace('/', '-') + ".ics");
                gateway.export(EVENTS, file, false);
                String text = Files.readString(file, StandardCharsets.UTF_8);
                assertEquals("20261130T140500Z", property(text, "DTSTAMP"), zone);
                assertEquals("20261201T150000Z", property(text, "DTSTART"), zone);
            }
        } finally {
            TimeZone.setDefault(host);
        }
    }
}
