package ats.calendar;

import ats.domain.CalendarEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

// Serializes CalendarEvent values to iCalendar text (RFC 5545, basic level): one VCALENDAR with one
// VEVENT per event. This is our own small serializer (the iCal4j library is not used).
//  - Lines end with CRLF; content lines longer than 75 octets are folded (CRLF + space) without ever
//    splitting a UTF-8 character.
//  - TEXT values are escaped: backslash, semicolon, comma and line breaks.
//  - Times: the appointment's local date and time are in the clinic time zone (America/Toronto by
//    default); DTSTART and DTEND are converted to UTC with java.time (daylight saving time included)
//    and written as UTC date-times (...Z). DTSTAMP is the export instant in UTC.
//  - UID: "appointment-<database id>@ats.soen342", stable across exports and free of personal data.
public final class IcsWriter {

    public static final String PRODID = "-//SOEN342//Appointment Tracking System//EN";
    public static final String CRLF = "\r\n";
    private static final int MAX_OCTETS = 75;
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");

    private final ZoneId zone;

    public IcsWriter(ZoneId zone) {
        this.zone = zone;
    }

    public ZoneId getZone() {
        return zone;
    }

    // the whole calendar; stamp is the export instant (DTSTAMP)
    public String write(List<CalendarEvent> events, Instant stamp) {
        StringBuilder out = new StringBuilder();
        line(out, "BEGIN:VCALENDAR");
        line(out, "VERSION:2.0");
        line(out, "PRODID:" + PRODID);
        line(out, "CALSCALE:GREGORIAN");
        line(out, "METHOD:PUBLISH");
        String dtstamp = UTC.format(stamp.atOffset(ZoneOffset.UTC));
        for (CalendarEvent e : events) {
            line(out, "BEGIN:VEVENT");
            line(out, "UID:" + uid(e));
            line(out, "DTSTAMP:" + dtstamp);
            ZonedDateTime[] times = instants(e);
            line(out, "DTSTART:" + UTC.format(times[0]));
            line(out, "DTEND:" + UTC.format(times[1]));
            line(out, "SUMMARY:" + escape(e.summary()));
            if (e.description() != null && !e.description().isBlank()) {
                line(out, "DESCRIPTION:" + escape(e.description()));
            }
            if (e.location() != null && !e.location().isBlank()) {
                line(out, "LOCATION:" + escape(e.location()));
            }
            line(out, "END:VEVENT");
        }
        line(out, "END:VCALENDAR");
        return out.toString();
    }

    // stable and privacy-safe: only the appointment's database id
    public static String uid(CalendarEvent e) {
        return "appointment-" + e.appointmentId() + "@ats.soen342";
    }

    // a local clinic date-time as a UTC date-time. A local time that does not exist (the hour skipped
    // when daylight saving time starts) is moved forward by the length of the gap; an ambiguous one (the
    // hour repeated when it ends) uses the earlier offset (ZonedDateTime.of rules).
    public String utc(LocalDateTime local) {
        return UTC.format(ZonedDateTime.of(local, zone).withZoneSameInstant(ZoneOffset.UTC));
    }

    // the event's start and end in UTC.
    //  - A start that does not exist in the clinic zone (inside the hour skipped when daylight saving time
    //    starts, detected with ZoneRules.getValidOffsets) is moved forward by the length of the gap
    //    (ZonedDateTime.of rule: 02:15 -> 03:15 EDT), and the end is that start plus the appointment's
    //    booked length (end - start in local time), so the appointment keeps its length.
    //  - Any other start is converted normally, and so is the end: an appointment across a change lasts
    //    the real elapsed time (01:30 EST to 03:30 EDT is one hour; 01:00 EDT to 03:00 EST is three).
    private ZonedDateTime[] instants(CalendarEvent e) {
        LocalDateTime start = e.date().atTime(e.start());
        LocalDateTime end = e.date().atTime(e.end());
        ZonedDateTime s = ZonedDateTime.of(start, zone).withZoneSameInstant(ZoneOffset.UTC);
        ZonedDateTime t;
        if (zone.getRules().getValidOffsets(start).isEmpty()) {
            t = s.plus(Duration.between(start, end));
        } else {
            t = ZonedDateTime.of(end, zone).withZoneSameInstant(ZoneOffset.UTC);
        }
        return new ZonedDateTime[] {s, t};
    }

    // RFC 5545 3.3.11 TEXT escaping
    public static String escape(String text) {
        StringBuilder s = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> s.append("\\\\");
                case ';' -> s.append("\\;");
                case ',' -> s.append("\\,");
                case '\r' -> {
                    s.append("\\n");
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                }
                case '\n' -> s.append("\\n");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        s.append(' ');   // other control characters are not allowed in TEXT
                    } else {
                        s.append(c);
                    }
                }
            }
        }
        return s.toString();
    }

    // RFC 5545 3.1: a content line of at most 75 octets, continuation lines start with one space
    public static String fold(String line) {
        StringBuilder out = new StringBuilder(line.length() + 8);
        int octets = 0;
        int i = 0;
        while (i < line.length()) {
            int cp = line.codePointAt(i);
            int n = Character.charCount(cp);
            int size = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (octets + size > MAX_OCTETS) {
                out.append(CRLF).append(' ');
                octets = 1;
            }
            out.appendCodePoint(cp);
            octets += size;
            i += n;
        }
        return out.toString();
    }

    private static void line(StringBuilder out, String content) {
        out.append(fold(content)).append(CRLF);
    }
}
