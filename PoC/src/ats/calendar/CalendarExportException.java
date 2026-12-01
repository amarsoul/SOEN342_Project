package ats.calendar;

// a calendar could not be written (invalid destination, existing file, I/O failure); the message says why
public class CalendarExportException extends RuntimeException {

    public CalendarExportException(String message) {
        super(message);
    }

    public CalendarExportException(String message, Throwable cause) {
        super(message, cause);
    }
}
