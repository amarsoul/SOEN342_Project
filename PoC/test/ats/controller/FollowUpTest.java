package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.Consultation;
import ats.domain.DomainException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO12 requestFollowUp: a Requested appointment linked to the consultation, with no slot, no
// professional and no number (Confirm Pending Appointment is a later phase).
class FollowUpTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Clinic.arrivedAndWithTremblay(file);
        app.console.startConsultation("A00001");
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    private static String message(Runnable r) {
        return assertThrows(DomainException.class, r::run).getMessage();
    }

    private static final String ROW = "SELECT a.status || '|' || COALESCE(a.appointment_number, '-') || '|' "
            + "|| COALESCE(a.professional_id, '-') || '|' || COALESCE(a.time_slot_id, '-') || '|' "
            + "|| COALESCE(a.appointment_date, '-') || '|' || a.preferred_time_frame || '|' || p.patient_code || '|' "
            + "|| s.service_code || '|' || u.username || '|' || c.id "
            + "FROM appointments a JOIN patients p ON p.id = a.patient_id JOIN service_types s ON s.id = a.service_type_id "
            + "JOIN user_accounts u ON u.id = a.booked_by_user_id JOIN consultations c ON c.id = a.follow_up_of_consultation_id";

    @Test
    void validRequestIsStoredAsRequestedWithoutASlot() {
        Appointment fa = app.console.requestFollowUp("ST1", "2026-11-30 to 2026-12-31");
        assertEquals(AppointmentStatus.REQUESTED, fa.getStatus());
        assertNull(fa.getAppointmentNumber());
        assertNull(fa.getTimeSlot());
        assertNull(fa.getProfessional());
        Consultation c = app.console.getCurrentConsultation();
        assertSame(c, fa.getFollowUpOf());
        assertEquals(List.of(fa), c.getFollowUps());
        assertEquals(List.of("REQUESTED|-|-|-|-|2026-11-30 to 2026-12-31|PT1|ST1|atremblay|1"), app.rows(ROW));

        // not a booking: the free slot stays free and no appointment number was used
        assertTrue(app.reg().timeSlots().find("S0010").isAvailable());
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments a JOIN time_slots s ON s.id = a.time_slot_id "
                + "WHERE s.slot_code = 'S0010'"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointment_resources"));
        assertEquals("A00003", app.reg().appointments().peekNextAppointmentNumber());
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'request follow-up appointment'"));
        assertTrue(app.console.getCurrentConsultation().isUnderway(), "the consultation goes on");
    }

    @Test
    void invalidRequestsStoreNothing() {
        long before = app.count("SELECT COUNT(*) FROM appointments");
        assertEquals("no service type with id ST9", message(() -> app.console.requestFollowUp("ST9", "2026-12-01 to 2026-12-31")));
        assertEquals("the preferred time frame must look like 2026-12-01 to 2026-12-31",
                message(() -> app.console.requestFollowUp("ST1", "next week")));
        assertEquals("the preferred time frame starts after it ends",
                message(() -> app.console.requestFollowUp("ST1", "2026-12-31 to 2026-12-01")));
        assertEquals("the preferred time frame is in the past",
                message(() -> app.console.requestFollowUp("ST1", "2026-11-01 to 2026-11-15")));
        // Cardiology (HP2) has a slot on 2026-12-01 only
        assertEquals("no availability for Cardiology consultation from 2026-12-05 to 2026-12-31; give another time frame",
                message(() -> app.console.requestFollowUp("ST2", "2026-12-05 to 2026-12-31")));
        assertEquals(before, app.count("SELECT COUNT(*) FROM appointments"));
        assertTrue(app.console.getCurrentConsultation().getFollowUps().isEmpty());
    }

    @Test
    void aConsultationMustBeUnderway() {
        app.console.recordObservations("Fine");
        app.console.endConsultation(null);
        assertEquals("start or resume a consultation first",
                message(() -> app.console.requestFollowUp("ST1", "2026-12-01 to 2026-12-31")));
        app.console.switchUser("admin");
        assertEquals("start or resume a consultation first",
                message(() -> app.console.requestFollowUp("ST1", "2026-12-01 to 2026-12-31")));
    }

    @Test
    void requestStaysLinkedToItsConsultationAfterRestart() {
        Appointment fa = app.console.requestFollowUp("ST3", "2026-12-01 to 2026-12-15");
        app.console.recordRecommendations("", "Primary care assessment within two weeks");
        app.console.endConsultation(null);
        app.close();

        app = Clinic.open(file);
        Appointment original = app.reg().appointments().find("A00001");
        Consultation c = original.getConsultation();
        assertEquals(1, c.getFollowUps().size());
        Appointment loaded = c.getFollowUps().get(0);
        assertSame(c, loaded.getFollowUpOf());
        assertSame(original.getPatient(), loaded.getPatient());
        assertSame(app.reg().serviceTypes().find("ST3"), loaded.getServiceType());
        assertSame(app.reg().users().find("atremblay"), loaded.getBookedBy());
        assertEquals(AppointmentStatus.REQUESTED, loaded.getStatus());
        assertEquals("2026-12-01 to 2026-12-15", loaded.getPreferredTimeFrame());
        assertNull(loaded.getTimeSlot());
        assertTrue(app.reg().appointments().getAll().contains(loaded));
        assertEquals(fa.getDbId(), loaded.getDbId());
        assertEquals("A00003", app.reg().appointments().peekNextAppointmentNumber());
        // UC1 bookings still work and do not see the request as a booking
        assertEquals("A00003", app.book("PT3", "ST3", Clinic.DEC_1, Clinic.DEC_1, "S0012"));
    }
}
