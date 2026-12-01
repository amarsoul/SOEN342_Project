package ats.calendar;

import ats.domain.CalendarEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

// The iCalendar implementation of the CalendarGateway: IcsWriter makes the text, this class writes it
// as a UTF-8 .ics file. The text is written to a temporary file in the destination folder, then moved
// into place, so a failure never leaves a truncated calendar or damages an existing file.
public final class IcsCalendarGateway implements CalendarGateway {

    public static final ZoneId CLINIC_ZONE = ZoneId.of("America/Toronto");

    private final IcsWriter writer;
    private final Supplier<Instant> clock;

    // the clinic time zone; DTSTAMP is the real instant of the export (Instant.now(), the same whatever
    // time zone the computer is set to). --today and SystemDate do not change it: they only give the
    // default start date of the selection (Console).
    public IcsCalendarGateway() {
        this(new IcsWriter(CLINIC_ZONE), Instant::now);
    }

    // clock: gives DTSTAMP; tests inject a fixed instant to get exact, repeatable files
    public IcsCalendarGateway(IcsWriter writer, Supplier<Instant> clock) {
        this.writer = writer;
        this.clock = clock;
    }

    @Override
    public String fileExtension() {
        return ".ics";
    }

    @Override
    public boolean exists(Path file) {
        // a folder is not an existing calendar: export() then rejects it, so nobody is asked to "replace" a folder
        return file != null && Files.isRegularFile(file.toAbsolutePath().normalize());
    }

    @Override
    public void export(List<CalendarEvent> events, Path file, boolean overwrite) {
        Path target = checkTarget(file, overwrite);
        String text = writer.write(events, clock.get());
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        Path folder = target.getParent();
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            throw new CalendarExportException("cannot create the folder " + folder + " (" + reason(e) + ")", e);
        }
        Path temporary = null;
        try {
            temporary = Files.createTempFile(folder, ".ats-calendar-", ".tmp");
            Files.write(temporary, bytes);
            if (overwrite) {
                move(temporary, target);
            } else {
                Files.move(temporary, target);   // refuses if the file appeared meanwhile
            }
            temporary = null;
        } catch (FileAlreadyExistsException e) {
            throw new CalendarExportException(target + " already exists; nothing was written", e);
        } catch (IOException e) {
            throw new CalendarExportException("cannot write " + target + " (" + reason(e) + ")", e);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // the temporary file is hidden and named .ats-calendar-*.tmp; nothing else to do
                }
            }
        }
    }

    // the absolute destination; it must end in .ics, not be a folder, and not exist unless overwrite
    private Path checkTarget(Path file, boolean overwrite) {
        if (file == null || file.getFileName() == null) {
            throw new CalendarExportException("give the calendar file name, ending in .ics");
        }
        Path target = file.toAbsolutePath().normalize();
        if (Files.isDirectory(target)) {
            throw new CalendarExportException(target + " is a folder; give a file name ending in .ics");
        }
        String name = target.getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(fileExtension()) || name.length() == fileExtension().length()) {
            throw new CalendarExportException("the calendar file must have the .ics extension: " + name);
        }
        if (Files.exists(target) && !overwrite) {
            throw new CalendarExportException(target + " already exists; confirm to replace it");
        }
        Path parent = target.getParent();
        if (Files.exists(parent) && !Files.isDirectory(parent)) {
            throw new CalendarExportException(parent + " is a file, not a folder");
        }
        return target;
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String reason(IOException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getClass().getSimpleName() + ": " + e.getMessage();
    }
}
