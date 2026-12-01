package ats.domain;

import java.time.LocalDate;
import java.time.LocalTime;

// One booked appointment as it may appear in an exported calendar: the privacy-safe representation
// handed to the CalendarGateway. It holds only what a calendar needs and is built only by
// bookedAppointment(...), which takes no patient, referral, clinical record or consultation, so no
// patient name, RAMQ or insurance number, contact detail, diagnosis, clinical reason, observation,
// recommendation or note can reach a calendar file. The same event is used for the three selections
// (a professional's calendar, a patient's calendar, a referral-type calendar).
//   appointmentId: the persistent (database) identity of the appointment, used for a stable UID
//   summary: always "Booked appointment"
//   description: appointment number, service type and professional (no patient data)
//   location: the clinic location of the booked slot
public record CalendarEvent(long appointmentId, String appointmentNumber, LocalDate date, LocalTime start,
                            LocalTime end, String summary, String description, String location) {

    public static final String SUMMARY = "Booked appointment";

    public CalendarEvent {
        if (appointmentNumber == null || appointmentNumber.isBlank() || date == null || start == null || end == null
                || summary == null || summary.isBlank()) {
            throw new DomainException("a calendar event needs an appointment number, a date, a start, an end and a summary");
        }
        if (!start.isBefore(end)) {
            throw new DomainException("appointment " + appointmentNumber + ": the start time " + start
                    + " is not before the end time " + end);
        }
    }

    public static CalendarEvent bookedAppointment(long appointmentId, String appointmentNumber, LocalDate date,
                                                  LocalTime start, LocalTime end, String serviceName,
                                                  String professionalName, String locationName) {
        String description = "Appointment " + appointmentNumber
                + (serviceName == null ? "" : "\nService: " + serviceName)
                + (professionalName == null ? "" : "\nWith: " + professionalName);
        return new CalendarEvent(appointmentId, appointmentNumber, date, start, end, SUMMARY, description, locationName);
    }
}
