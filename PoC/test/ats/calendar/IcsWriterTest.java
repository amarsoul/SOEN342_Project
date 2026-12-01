package ats.calendar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.domain.CalendarEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

// IcsWriter: the iCalendar text (RFC 5545, basic level): structure, required properties, UTC times from
// the clinic time zone (with daylight saving time), CRLF, TEXT escaping, folding at 75 octets without
// splitting UTF-8 characters, empty calendars, stable UIDs.
class IcsWriterTest {

    private static final ZoneId TORONTO = ZoneId.of("America/Toronto");
    private static final Instant STAMP = Instant.parse("2026-11-30T14:05:00Z");
    private final IcsWriter writer = new IcsWriter(TORONTO);

    private static CalendarEvent event(long id, String number, String date, String start, String end) {
        return CalendarEvent.bookedAppointment(id, number, LocalDate.parse(date), LocalTime.parse(start),
                LocalTime.parse(end), "Family medicine consultation", "Dr. Amelie Tremblay", "Main Clinic");
    }

    // the logical content lines (folding undone, CRLF removed)
    static List<String> unfolded(String ics) {
        return List.of(ics.replace("\r\n ", "").split("\r\n"));
    }

    private static List<List<String>> events(String ics) {
        List<List<String>> result = new ArrayList<>();
        List<String> current = null;
        for (String line : unfolded(ics)) {
            if (line.equals("BEGIN:VEVENT")) {
                current = new ArrayList<>();
            } else if (line.equals("END:VEVENT")) {
                result.add(current);
                current = null;
            } else if (current != null) {
                current.add(line);
            }
        }
        return result;
    }

    private static String value(List<String> event, String name) {
        List<String> found = event.stream().filter(l -> l.startsWith(name + ":")).toList();
        assertEquals(1, found.size(), name + " exactly once in " + event);
        return found.get(0).substring(name.length() + 1);
    }

    @Test
    void aCalendarHasTheBasicStructureAndEveryEventItsRequiredProperties() {
        String ics = writer.write(List.of(event(7, "A00001", "2026-12-01", "10:00", "11:00"),
                event(9, "A00002", "2026-12-02", "09:00", "09:30")), STAMP);
        List<String> lines = unfolded(ics);
        assertEquals(List.of("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//SOEN342//Appointment Tracking System//EN",
                "CALSCALE:GREGORIAN", "METHOD:PUBLISH"), lines.subList(0, 5));
        assertEquals("END:VCALENDAR", lines.get(lines.size() - 1));
        assertEquals(1, lines.stream().filter(l -> l.equals("BEGIN:VCALENDAR")).count());
        List<List<String>> events = events(ics);
        assertEquals(2, events.size());
        assertEquals(2, lines.stream().filter(l -> l.equals("END:VEVENT")).count());
        for (List<String> e : events) {
            for (String p : List.of("UID", "DTSTAMP", "DTSTART", "DTEND", "SUMMARY")) {
                value(e, p);
            }
            assertEquals("Booked appointment", value(e, "SUMMARY"));
            assertEquals("20261130T140500Z", value(e, "DTSTAMP"));
            assertTrue(value(e, "DTSTART").compareTo(value(e, "DTEND")) < 0, "DTSTART before DTEND");
        }
        assertEquals("appointment-7@ats.soen342", value(events.get(0), "UID"));
        assertEquals("20261201T150000Z", value(events.get(0), "DTSTART"));
        assertEquals("20261201T160000Z", value(events.get(0), "DTEND"));
        assertEquals("Appointment A00001\\nService: Family medicine consultation\\nWith: Dr. Amelie Tremblay",
                value(events.get(0), "DESCRIPTION"));
        assertEquals("Main Clinic", value(events.get(0), "LOCATION"));
    }

    @Test
    void linesEndWithCrlfOnly() {
        String ics = writer.write(List.of(event(1, "A00001", "2026-12-01", "10:00", "11:00")), STAMP);
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"));
        for (int i = 0; i < ics.length(); i++) {
            if (ics.charAt(i) == '\n') {
                assertEquals('\r', ics.charAt(i - 1), "LF without CR at " + i);
            }
            if (ics.charAt(i) == '\r') {
                assertEquals('\n', ics.charAt(i + 1), "CR without LF at " + i);
            }
        }
    }

    @Test
    void localClinicTimesAreConvertedToUtcWithDaylightSavingTime() {
        // standard time (UTC-5) and daylight time (UTC-4)
        assertEquals("20261130T140000Z", writer.utc(LocalDateTime.of(2026, 11, 30, 9, 0)));
        assertEquals("20260715T130000Z", writer.utc(LocalDateTime.of(2026, 7, 15, 9, 0)));
        // 2027-03-14: 02:00 EST becomes 03:00 EDT
        assertEquals("20270314T063000Z", writer.utc(LocalDateTime.of(2027, 3, 14, 1, 30)));
        assertEquals("20270314T073000Z", writer.utc(LocalDateTime.of(2027, 3, 14, 3, 30)));
        assertEquals("20270314T073000Z", writer.utc(LocalDateTime.of(2027, 3, 14, 2, 30)), "skipped hour moved forward");
        // 2026-11-01: 02:00 EDT becomes 01:00 EST; 01:30 happens twice, the earlier offset is used
        assertEquals("20261101T053000Z", writer.utc(LocalDateTime.of(2026, 11, 1, 1, 30)));
        assertEquals("20261101T073000Z", writer.utc(LocalDateTime.of(2026, 11, 1, 2, 30)));

        // an event across the change lasts its real length: 01:00 EDT to 03:00 EST is 3 hours
        List<String> e = events(writer.write(List.of(event(1, "A00001", "2026-11-01", "01:00", "03:00")), STAMP)).get(0);
        assertEquals("20261101T050000Z", value(e, "DTSTART"));
        assertEquals("20261101T080000Z", value(e, "DTEND"));
        // a slot inside the skipped hour (02:30-03:30 on 2027-03-14) still ends after it starts: the
        // start moves to 03:30 EDT and the event keeps its 60 minutes
        e = events(writer.write(List.of(event(2, "A00002", "2027-03-14", "02:30", "03:30")), STAMP)).get(0);
        assertEquals("20270314T073000Z", value(e, "DTSTART"));
        assertEquals("20270314T083000Z", value(e, "DTEND"));
        e = events(writer.write(List.of(event(3, "A00003", "2027-03-14", "02:30", "03:15")), STAMP)).get(0);
        assertEquals("20270314T073000Z", value(e, "DTSTART"));
        assertEquals("20270314T081500Z", value(e, "DTEND"));
        // another clinic zone gives other UTC times
        assertEquals("20261130T080000Z", new IcsWriter(ZoneId.of("Europe/Paris")).utc(LocalDateTime.of(2026, 11, 30, 9, 0)));
    }

    @Test
    void textValuesAreEscaped() {
        assertEquals("a\\\\b\\; c\\, d\\nline 2\\nline 3\\nline 4", IcsWriter.escape("a\\b; c, d\nline 2\r\nline 3\rline 4"));
        assertEquals("tab here", IcsWriter.escape("tab\there"));
        CalendarEvent e = new CalendarEvent(3, "A00003", LocalDate.of(2026, 12, 1), LocalTime.of(10, 0),
                LocalTime.of(11, 0), "Booked appointment", "Room 2; floor 1, wing \"B\"\nbring card", "Main Clinic, Suite 4");
        List<String> lines = unfolded(writer.write(List.of(e), STAMP));
        assertTrue(lines.contains("DESCRIPTION:Room 2\\; floor 1\\, wing \"B\"\\nbring card"), lines.toString());
        assertTrue(lines.contains("LOCATION:Main Clinic\\, Suite 4"));
    }

    @Test
    void longLinesAreFoldedWithoutSplittingUtf8Characters() {
        String text = "Clinique Montréal-Ést — salle éèêë 😀 ".repeat(8);
        CalendarEvent e = new CalendarEvent(4, "A00004", LocalDate.of(2026, 12, 1), LocalTime.of(10, 0),
                LocalTime.of(11, 0), "Booked appointment", text, "Hôpital Élise");
        String ics = writer.write(List.of(e), STAMP);
        byte[] bytes = ics.getBytes(StandardCharsets.UTF_8);
        assertEquals(ics, new String(bytes, StandardCharsets.UTF_8), "valid UTF-8 round trip");
        int folded = 0;
        for (String physical : ics.split("\r\n")) {
            assertTrue(physical.getBytes(StandardCharsets.UTF_8).length <= 75, "at most 75 octets: " + physical);
            assertFalse(physical.contains("�"), "no broken character");
            if (physical.startsWith(" ")) {
                folded++;
            }
        }
        assertTrue(folded >= 5, "the description is folded");
        assertTrue(unfolded(ics).contains("DESCRIPTION:" + IcsWriter.escape(text)), "unfolding restores the text");
        assertTrue(unfolded(ics).contains("LOCATION:Hôpital Élise"), "Unicode preserved");
        assertEquals("A", IcsWriter.fold("A"));
        assertEquals("x".repeat(75) + "\r\n " + "x".repeat(5), IcsWriter.fold("x".repeat(80)));
    }

    @Test
    void anEmptyCalendarIsValidAndHasNoEvent() {
        String ics = writer.write(List.of(), STAMP);
        assertEquals("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//SOEN342//Appointment Tracking System//EN\r\n"
                + "CALSCALE:GREGORIAN\r\nMETHOD:PUBLISH\r\nEND:VCALENDAR\r\n", ics);
    }

    @Test
    void theUidIsStableAndHoldsOnlyTheAppointmentIdentity() {
        CalendarEvent e = event(42, "A00042", "2026-12-01", "10:00", "11:00");
        String first = writer.write(List.of(e), STAMP);
        String again = writer.write(List.of(event(42, "A00042", "2026-12-01", "10:00", "11:00")), STAMP);
        assertEquals(first, again, "same data, same text");
        assertEquals("appointment-42@ats.soen342", IcsWriter.uid(e));
        Matcher m = Pattern.compile("UID:([^\\r]*)").matcher(first);
        assertTrue(m.find());
        assertEquals("appointment-42@ats.soen342", m.group(1));
    }

    // the exported length in minutes and the two UTC values of a one-event calendar
    private List<String> exported(String date, String start, String end) {
        List<String> e = events(writer.write(List.of(event(1, "A00001", date, start, end)), STAMP)).get(0);
        String from = value(e, "DTSTART");
        String to = value(e, "DTEND");
        long minutes = Duration.between(utcInstant(from), utcInstant(to)).toMinutes();
        return List.of(from, to, String.valueOf(minutes));
    }

    private static Instant utcInstant(String value) {
        return Instant.parse(value.substring(0, 4) + "-" + value.substring(4, 6) + "-" + value.substring(6, 11) + ":"
                + value.substring(11, 13) + ":" + value.substring(13, 15) + "Z");
    }

    @Test
    void anAppointmentStartingInTheSkippedSpringHourKeepsItsLength() {
        // 2027-03-14 in Toronto: 02:00 EST jumps to 03:00 EDT, so 02:00-02:59 does not exist. Such a start
        // moves forward by the gap (02:15 -> 03:15 EDT) and the appointment keeps its booked length.
        assertEquals(List.of("20270314T071500Z", "20270314T084500Z", "90"), exported("2027-03-14", "02:15", "03:45"));
        assertEquals(List.of("20270314T073000Z", "20270314T084500Z", "75"), exported("2027-03-14", "02:30", "03:45"));
        assertEquals(List.of("20270314T073000Z", "20270314T083000Z", "60"), exported("2027-03-14", "02:30", "03:30"));
    }

    @Test
    void aValidStartIsConvertedNormallyAndTheRealElapsedTimeIsKept() {
        // across spring forward: 01:30 EST to 03:30 EDT is one real hour, not two
        assertEquals(List.of("20270314T063000Z", "20270314T073000Z", "60"), exported("2027-03-14", "01:30", "03:30"));
        // winter (EST, UTC-5) and summer (EDT, UTC-4)
        assertEquals(List.of("20261130T140000Z", "20261130T143000Z", "30"), exported("2026-11-30", "09:00", "09:30"));
        assertEquals(List.of("20260715T130000Z", "20260715T140000Z", "60"), exported("2026-07-15", "09:00", "10:00"));
        // across fall back: 01:00 EDT to 03:00 EST is three real hours
        assertEquals(List.of("20261101T050000Z", "20261101T080000Z", "180"), exported("2026-11-01", "01:00", "03:00"));

        // DTSTART always precedes DTEND: every start from 00:00 to 23:45 (every 15 minutes) with lengths of
        // 15 minutes to 3 hours, on both change days of 2026 and 2027 and on an ordinary day
        for (String day : List.of("2026-03-08", "2026-11-01", "2027-03-14", "2027-11-07", "2026-11-30")) {
            for (int start = 0; start < 24 * 60; start += 15) {
                for (int length = 15; length <= 180 && start + length < 24 * 60; length += 15) {
                    LocalTime from = LocalTime.MIDNIGHT.plusMinutes(start);
                    List<String> times = exported(day, from.toString(), from.plusMinutes(length).toString());
                    assertTrue(Long.parseLong(times.get(2)) > 0, day + " " + from + " +" + length + ": " + times);
                }
            }
        }
    }
}
