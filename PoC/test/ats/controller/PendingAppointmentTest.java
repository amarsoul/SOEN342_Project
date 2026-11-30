package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.Consultation;
import ats.domain.DomainException;
import ats.domain.Priority;
import ats.domain.ReferralStatus;
import ats.domain.Repetition;
import ats.domain.SystemDate;
import ats.domain.TimeSlot;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Confirm Pending Appointment for the follow-up requests of UC2 (CO12): staff list, select, see the
// service and time frame, choose a proposed slot and confirm it (number, slot, professional, times,
// referral, resources, log, in one transaction, the follow-up link kept), or reject it (Cancelled).
// Set-up (Clinic): A00001 (PT1, HP1, today) and A00002 exist; Dr. Tremblay (HP1) has two more slots,
// S0016 on 2026-12-07 and S0017 on 2026-12-08, 09:00-09:30; during the A00001 consultation she requests
// a follow-up for "2026-12-01 to 2026-12-31". The free slot S0010 (today 09:30) is outside that range.
class PendingAppointmentTest {

    private static final String ROW = "SELECT COALESCE(a.appointment_number, '-') || '|' || a.status || '|' "
            + "|| COALESCE(h.professional_code, '-') || '|' || COALESCE(t.slot_code, '-') || '|' "
            + "|| COALESCE(a.appointment_date, '-') || '|' || COALESCE(a.start_time, '-') || '|' "
            + "|| COALESCE(a.end_time, '-') || '|' || COALESCE(c.appointment_number, '-') || '|' || u.username || '|' "
            + "|| a.preferred_time_frame FROM appointments a JOIN user_accounts u ON u.id = a.booked_by_user_id "
            + "LEFT JOIN healthcare_professionals h ON h.id = a.professional_id "
            + "LEFT JOIN time_slots t ON t.id = a.time_slot_id "
            + "LEFT JOIN consultations k ON k.id = a.follow_up_of_consultation_id "
            + "LEFT JOIN appointments c ON c.id = k.appointment_id "
            + "WHERE a.follow_up_of_consultation_id IS NOT NULL";
    private static final String FRAME = "2026-12-01 to 2026-12-31";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;
    private TestApp other;

    @AfterEach
    void stop() {
        if (other != null) {
            other.close();
        }
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    // the set-up above, with a follow-up for serviceTypeId; the current user is admin
    private void followUpRequested(String serviceTypeId) {
        file = tmp.resolve("ats.db");
        app = Clinic.arrivedAndWithTremblay(file);
        app.console.switchUser("admin");
        app.console.startAvailability("HP1");
        app.console.specifyAvailability("Main Clinic", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 8),
                Repetition.DAILY, Set.of(), null, LocalTime.of(9, 0), LocalTime.of(9, 30), 30);
        assertEquals(2, app.console.confirmAvailability());
        app.console.switchUser("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Cough, no fever");
        app.console.requestFollowUp(serviceTypeId, FRAME);
        app.console.endConsultation(null);
        app.console.switchUser("admin");
    }

    private static String message(Runnable r) {
        return assertThrows(DomainException.class, r::run).getMessage();
    }

    private List<String> slotIds(List<TimeSlot> slots) {
        return slots.stream().map(TimeSlot::getId).toList();
    }

    private String row() {
        return app.rows(ROW).get(0);
    }

    @Test
    void followUpRequestIsConfirmedWithItsSlotNumberAndConsultationLink() {
        followUpRequested("ST1");
        assertEquals("-|REQUESTED|-|-|-|-|-|A00001|atremblay|" + FRAME, row());

        List<Appointment> pending = app.console.listPendingAppointments();
        assertEquals(1, pending.size());
        assertEquals("PT1 Emilie Lavoie, ST1 Family medicine consultation, preferred " + FRAME
                + ", follow-up of appointment A00001 (Am\u00e9lie Tremblay, 2026-11-30), requested by atremblay",
                pending.get(0).pendingDescription());
        String details = app.console.selectPendingAppointment(1);
        assertTrue(details.contains("Preferred time frame: " + FRAME), details);
        assertEquals(List.of("S0016", "S0017"), slotIds(app.console.searchSlotsForPending()));
        assertEquals("slot S0010 is not in the proposed list for " + FRAME,
                message(() -> app.console.selectSlotForPending("S0010")), "a slot outside the time frame");

        assertTrue(app.console.selectSlotForPending("S0016").contains("Date and time: 2026-12-07 09:00-09:30"));
        String done = app.console.confirmPendingAppointment();
        assertTrue(done.startsWith("Appointment A00003 confirmed."), done);
        assertEquals("A00003|CONFIRMED|HP1|S0016|2026-12-07|09:00|09:30|A00001|atremblay|" + FRAME, row());
        assertEquals(List.of("confirm pending appointment|admin|PT1"), app.rows("SELECT l.action || '|' || u.username "
                + "|| '|' || p.patient_code FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                + "JOIN patients p ON p.id = l.patient_id WHERE l.action = 'confirm pending appointment'"));
        Appointment a = app.reg().appointments().find("A00003");
        Consultation c = app.reg().appointments().find("A00001").getConsultation();
        assertSame(c, a.getFollowUpOf());
        assertSame(a, app.reg().timeSlots().find("S0016").getOccupant());
        assertTrue(app.console.listPendingAppointments().isEmpty());

        app = Desk.restart(app, "admin");
        a = app.reg().appointments().find("A00003");
        c = app.reg().appointments().find("A00001").getConsultation();
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
        assertSame(c, a.getFollowUpOf());
        assertTrue(c.getFollowUps().contains(a));
        assertSame(a, a.getTimeSlot().getOccupant());
        assertFalse(a.getTimeSlot().isAvailable());
        assertEquals("A00004", app.book("PT3", "ST1", LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8), "S0017"));
    }

    @Test
    void occupiedSlotsAreNotProposedAndAreRefusedAtConfirmation() {
        followUpRequested("ST1");
        assertEquals("A00003", app.book("PT3", "ST1", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7), "S0016"));
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        assertEquals(List.of("S0017"), slotIds(app.console.searchSlotsForPending()));
        app.console.selectSlotForPending("S0017");

        other = TestApp.start(file);   // another program books S0017 meanwhile
        SystemDate.setToday(Clinic.NOV_30);
        assertEquals("A00004", other.book("PT2", "ST1", LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8), "S0017"));

        assertEquals("slot no longer available", message(() -> app.console.confirmPendingAppointment()));
        assertEquals("-|REQUESTED|-|-|-|-|-|A00001|atremblay|" + FRAME, row());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'confirm pending appointment'"));
        assertNull(app.console.getCurrentPending(), "memory was reloaded");
        assertEquals(1, app.console.listPendingAppointments().size());
        app.console.selectPendingAppointment(1);
        assertEquals("no slots available for Family medicine consultation from 2026-12-01 to 2026-12-31; "
                + "reject the request or try again later", message(() -> app.console.searchSlotsForPending()));
    }

    @Test
    void referralIsRequiredAndScheduledForAReferralOnlyFollowUp() {
        followUpRequested("ST2");   // Cardiology, Dr. Bouchard's slot S0011 on 2026-12-01
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        assertEquals(List.of("S0011"), slotIds(app.console.searchSlotsForPending()));
        assertEquals("referral required, none found", message(() -> app.console.selectSlotForPending("S0011")));
        assertTrue(app.reg().timeSlots().find("S0011").isAvailable());

        app.console.switchUser("atremblay");
        Desk.issue(app, "PT1", "Cardiology", null, "Follow-up of chest pain", Priority.HIGH);
        app.console.switchUser("admin");
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.searchSlotsForPending();
        assertTrue(app.console.selectSlotForPending("S0011").contains("Referral: R1, priority HIGH"));
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00003 confirmed."));
        assertEquals("A00003|R1|SCHEDULED", app.rows("SELECT a.appointment_number || '|' || r.referral_number || '|' "
                + "|| r.status FROM appointments a JOIN referrals r ON r.id = a.referral_id").get(0));
        assertEquals(ReferralStatus.SCHEDULED, app.reg().referrals().find("R1").getStatus());
    }

    @Test
    void resourcesAreCheckedAndAllocated() {
        followUpRequested("ST1");
        // one examination room, needed by ST1 and ST3; Dr. Gagnon (ST3) also works on 2026-12-07 09:00
        Clinic.exec(file, "INSERT INTO resources(name, type, quantity, location_id) VALUES ('Exam room 1', 'ROOM', 1, 1)");
        Clinic.exec(file, "INSERT INTO resource_requirements(service_type_id, resource_id, quantity_needed) "
                + "SELECT s.id, r.id, 1 FROM service_types s, resources r WHERE s.service_code IN ('ST1', 'ST3')");
        app = Desk.restart(app, "admin");
        app.console.startAvailability("HP3");
        app.console.specifyAvailability("Main Clinic", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7),
                Repetition.DAILY, Set.of(), null, LocalTime.of(9, 0), LocalTime.of(9, 30), 30);
        assertEquals(1, app.console.confirmAvailability());
        assertEquals("A00003", app.book("PT3", "ST3", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7), "S0018"));

        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        assertEquals(List.of("S0017"), slotIds(app.console.searchSlotsForPending()),
                "S0016 is at the same time as A00003, and the only room is used");
        app.console.selectSlotForPending("S0017");
        app.console.confirmPendingAppointment();
        assertEquals(List.of("A00003|Exam room 1", "A00004|Exam room 1"), app.rows("SELECT a.appointment_number || '|' "
                + "|| r.name FROM appointment_resources ar JOIN appointments a ON a.id = ar.appointment_id "
                + "JOIN resources r ON r.id = ar.resource_id ORDER BY a.appointment_number"));
    }

    @Test
    void rejectedRequestIsCancelledKeepsItsLinkAndFreesTheHeldSlot() {
        followUpRequested("ST1");
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.searchSlotsForPending();
        app.console.selectSlotForPending("S0016");
        assertFalse(app.reg().timeSlots().find("S0016").isAvailable(), "held while the request is selected");

        assertEquals("The request for Emilie Lavoie (Family medicine consultation) is CANCELLED.",
                app.console.rejectPendingAppointment());
        assertEquals("-|CANCELLED|-|-|-|-|-|A00001|atremblay|" + FRAME, row());
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'reject pending appointment'"));
        assertTrue(app.reg().timeSlots().find("S0016").isAvailable());
        assertTrue(app.console.listPendingAppointments().isEmpty());
        assertEquals("list the pending appointment requests first", message(() -> app.console.selectPendingAppointment(1)));

        app = Desk.restart(app, "admin");
        Consultation c = app.reg().appointments().find("A00001").getConsultation();
        assertEquals(1, c.getFollowUps().size());
        assertEquals(AppointmentStatus.CANCELLED, c.getFollowUps().get(0).getStatus());
        assertSame(c, c.getFollowUps().get(0).getFollowUpOf());
        assertTrue(app.console.listPendingAppointments().isEmpty());
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments WHERE follow_up_of_consultation_id IS NOT NULL"),
                "the request is not deleted");
    }

    @Test
    void failedConfirmationOrRejectionLeavesTheRequestPending() {
        followUpRequested("ST1");
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.searchSlotsForPending();
        app.console.selectSlotForPending("S0016");
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");   // the last statement of the transaction

        assertThrows(PersistenceException.class, () -> app.console.confirmPendingAppointment());
        assertEquals("-|REQUESTED|-|-|-|-|-|A00001|atremblay|" + FRAME, row());
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointment_resources"));
        assertNull(app.console.getCurrentPending());
        assertTrue(app.reg().timeSlots().find("S0016").isAvailable(), "memory was reloaded");
        Appointment reloaded = app.console.listPendingAppointments().get(0);
        assertEquals(AppointmentStatus.REQUESTED, reloaded.getStatus());
        assertNull(reloaded.getAppointmentNumber());

        app.console.selectPendingAppointment(1);
        assertThrows(PersistenceException.class, () -> app.console.rejectPendingAppointment());
        assertEquals("-|REQUESTED|-|-|-|-|-|A00001|atremblay|" + FRAME, row());

        Clinic.dropTrigger(file);
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.searchSlotsForPending();
        app.console.selectSlotForPending("S0016");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00003 confirmed."),
                "no number was used by the failure");
    }

    @Test
    void twoProgramsCannotBothDecideTheSameRequest() {
        followUpRequested("ST1");
        other = TestApp.start(file);
        SystemDate.setToday(Clinic.NOV_30);
        for (TestApp t : List.of(app, other)) {
            t.console.listPendingAppointments();
            t.console.selectPendingAppointment(1);
            t.console.searchSlotsForPending();
        }
        app.console.selectSlotForPending("S0016");
        other.console.selectSlotForPending("S0017");

        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00003 confirmed."));
        String already = "this appointment request was already confirmed or rejected in another session";
        assertEquals(already, message(() -> other.console.confirmPendingAppointment()));
        assertEquals("A00003|CONFIRMED|HP1|S0016|2026-12-07|09:00|09:30|A00001|atremblay|" + FRAME, row());
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments a JOIN time_slots t ON t.id = a.time_slot_id "
                + "WHERE t.slot_code = 'S0017'"));
        assertTrue(other.console.listPendingAppointments().isEmpty(), "the second program reloaded the decision");
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'confirm pending appointment'"));
    }

    @Test
    void rejectionAfterAConfirmationElsewhereIsRefused() {
        followUpRequested("ST1");
        other = TestApp.start(file);
        SystemDate.setToday(Clinic.NOV_30);
        other.console.listPendingAppointments();
        other.console.selectPendingAppointment(1);
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.searchSlotsForPending();
        app.console.selectSlotForPending("S0017");
        app.console.confirmPendingAppointment();

        assertEquals("this appointment request was already confirmed or rejected in another session",
                message(() -> other.console.rejectPendingAppointment()));
        assertEquals("A00003|CONFIRMED|HP1|S0017|2026-12-08|09:00|09:30|A00001|atremblay|" + FRAME, row());
    }

    @Test
    void onlyAdministrativeStaffDecidePendingRequests() {
        followUpRequested("ST1");
        app.console.switchUser("atremblay");
        String denied = "access denied: only administrative staff can confirm pending appointments";
        assertEquals(denied, message(() -> app.console.listPendingAppointments()));
        assertEquals(denied, message(() -> app.console.selectPendingAppointment(1)));
        assertEquals(denied, message(() -> app.console.confirmPendingAppointment()));
        assertEquals(denied, message(() -> app.console.rejectPendingAppointment()));
        assertEquals("-|REQUESTED|-|-|-|-|-|A00001|atremblay|" + FRAME, row());
    }
}
