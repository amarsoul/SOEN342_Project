package ats.calendar;

import ats.domain.CalendarEvent;
import java.nio.file.Path;
import java.util.List;

// Gateway (Fowler, PoEAA) between the system and the external calendar format: the controller hands
// over privacy-safe CalendarEvent values and a destination; the gateway alone knows the file format
// (iCalendar, RFC 5545), its encoding and how the file is written. Another implementation (for example
// one built on the iCal4j library) can replace IcsCalendarGateway without changing the controller.
public interface CalendarGateway {

    // the file extension the gateway writes, with the dot (".ics")
    String fileExtension();

    // true if a file already exists at file (the caller then asks before replacing it); false for a folder
    boolean exists(Path file);

    // writes the events, in the given order, as one calendar file. An existing file is replaced only
    // when overwrite is true. On any failure a CalendarExportException is thrown and an existing file
    // is left as it was (no partial file is left behind).
    void export(List<CalendarEvent> events, Path file, boolean overwrite);
}
