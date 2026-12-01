package ats.controller;

import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.CalendarExportSelection;
import ats.domain.DomainException;
import ats.domain.Priority;
import ats.domain.ReferralStatus;
import ats.domain.ResourceType;
import ats.domain.TimeSlot;
import ats.domain.WaitingListEntry;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Task 11, Request Appointment: a Patient account (for itself) or Administrative Staff / the Clinic
// Administrator (for a patient) request an appointment; it is stored as REQUESTED with its slot reserved,
// its resources allocated and NO appointment number; staff later confirm it (same row, next A-number) or
// reject it (Cancelled, slot and resources freed). The numbers in the comments are the items of Task 11.
// Set-up (Ward): ST1 Family medicine on 2026-12-02 at 09:00 with HP1 Dr. Tremblay (S0017) and HP6
// Dr. Martin (S0015), 09:30 with HP1 (S0018); ST2 Cardiology (referral required) with HP2 (S0011,
// 2026-12-01) and HP7 (S0016, 2026-12-03). PT4 Jeanne Martel (account jmartel) and PT5 Paul Ouellet
// (account pouellet) are registered with Task 10's Register Patient. Synthetic data only.
class RequestAppointmentTest {

    private static final LocalDate DEC_2 = Ward.DEC_2;
    private static final String SUBMITTED = "Appointment request submitted. Status: REQUESTED. Awaiting administrative "
            + "confirmation.";
    private static final String ROW = "SELECT COALESCE(a.appointment_number, '-') || '|' || a.status || '|' "
            + "|| p.patient_code || '|' || COALESCE(h.professional_code, '-') || '|' || COALESCE(t.slot_code, '-') || '|' "
            + "|| COALESCE(a.appointment_date, '-') || '|' || COALESCE(a.start_time, '-') || '|' || COALESCE(a.end_time, '-') "
            + "|| '|' || s.service_code || '|' || u.username || '|' || COALESCE(r.referral_number, '-') "
            + "FROM appointments a JOIN patients p ON p.id = a.patient_id JOIN user_accounts u ON u.id = a.booked_by_user_id "
            + "JOIN service_types s ON s.id = a.service_type_id "
            + "LEFT JOIN healthcare_professionals h ON h.id = a.professional_id "
            + "LEFT JOIN time_slots t ON t.id = a.time_slot_id LEFT JOIN referrals r ON r.id = a.referral_id ";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;
    private TestApp other;

    @BeforeEach
    void open() {
        file = tmp.resolve("ats.db");
        app = Ward.open(file);
        assertEquals("PT4", app.console.registerPatient("Jeanne", "Martel", "438-555-0177", LocalDate.of(1990, 5, 14),
                null, null, "jmartel").patientId());
        assertEquals("PT5", app.console.registerPatient("Paul", "Ouellet", null, LocalDate.of(1985, 2, 3),
                null, null, "pouellet").patientId());
    }

    @AfterEach
    void stop() {
        if (other != null) {
            other.close();
        }
        app.close();
        Clinic.reset();
        assertRequestIntegrity(file);
    }

    // what must hold after every test: foreign keys, integrity, no double booking, and the two kinds of
    // REQUESTED rows only (a slotless CO12 follow-up, or a request holding a slot with no number)
    static void assertRequestIntegrity(Path file) {
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
        assertEquals(List.of("ok"), TestApp.rows(file, "PRAGMA integrity_check"));
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM (SELECT time_slot_id FROM appointments "
                + "WHERE time_slot_id IS NOT NULL GROUP BY time_slot_id HAVING COUNT(*) > 1)"), "double booked slot");
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED' AND NOT ("
                + "(follow_up_of_consultation_id IS NOT NULL AND time_slot_id IS NULL AND professional_id IS NULL "
                + "AND appointment_number IS NULL) OR (follow_up_of_consultation_id IS NULL AND time_slot_id IS NOT NULL "
                + "AND professional_id IS NOT NULL AND appointment_number IS NULL AND appointment_date IS NOT NULL))"),
                "a REQUESTED row of neither kind");
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM appointment_resources ar JOIN appointments a "
                + "ON a.id = ar.appointment_id WHERE a.status = 'CANCELLED'"), "a cancelled request keeps resources");
    }

    // ------------------------------------------------------------------ helpers

    private TestApp as(String username) {
        app.console.switchUser(username);
        return app;
    }

    // the whole request as the current user; returns the submission message
    private String request(TestApp on, String patientId, String serviceTypeId, LocalDate from, LocalDate to, String slot) {
        on.console.startAppointmentRequest(patientId);
        on.console.searchAppointmentRequestSlots(serviceTypeId, from, to);
        on.console.selectAppointmentRequestSlot(slot);
        return on.console.submitAppointmentRequest();
    }

    private static List<String> ids(List<TimeSlot> slots) {
        return slots.stream().map(TimeSlot::getId).toList();
    }

    private String row(String where) {
        return app.rows(ROW + where).get(0);
    }

    private long allocations() {
        return app.count("SELECT COUNT(*) FROM appointment_resources");
    }

    private void examRoom(int quantity) {
        as("cadmin");
        app.console.addResource("Exam room", ResourceType.ROOM, quantity, "Main Clinic");
        app.console.defineResourceRequirement("ST1", "Exam room", 1);
        as("admin");
    }

    // the pending request of patientId in the list of option 13, selected; returns the details shown
    private String selectPendingOf(TestApp on, String patientId) {
        List<Appointment> pending = on.console.listPendingAppointments();
        for (int i = 0; i < pending.size(); i++) {
            if (pending.get(i).getPatient().getPatientId().equals(patientId)) {
                return on.console.selectPendingAppointment(i + 1);
            }
        }
        throw new AssertionError("no pending request of " + patientId);
    }

    private String ownedBy(String slotId) {
        Appointment a = app.reg().timeSlots().find(slotId).getOccupant();
        return a == null ? "free" : a.getPatient().getPatientId() + "/" + a.getStatus();
    }

    // ================================================================== authorization (1-6)

    @Test
    void patientRequestsForThemselvesWithoutGivingAnId() {   // 1
        as("jmartel");
        assertTrue(app.console.requestsForOwnPatient());
        assertTrue(app.console.startAppointmentRequest(null).startsWith("PT4  Jeanne Martel"));
        assertEquals(List.of("S0017", "S0015", "S0018"), ids(app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)));
        String details = app.console.selectAppointmentRequestSlot("S0017");
        assertTrue(details.contains("Date and time: 2026-12-02 09:00-09:30"), details);
        assertTrue(details.contains("Status: REQUESTED"), details);
        String done = app.console.submitAppointmentRequest();
        assertEquals(SUBMITTED + "\n  Date and time: 2026-12-02 09:00-09:30\n  Service: Family medicine consultation"
                + "\n  Professional: Dr. Amélie Tremblay\n  Location: Main Clinic", done);
        assertFalse(done.contains("A0"), "no appointment number is shown");
        assertEquals("-|REQUESTED|PT4|HP1|S0017|2026-12-02|09:00|09:30|ST1|jmartel|-", row("WHERE p.patient_code = 'PT4'"));
        // the patient's own id is accepted too
        assertTrue(app.console.startAppointmentRequest("pt4").startsWith("PT4"));
        app.console.cancelAppointmentRequest();
    }

    @Test
    void patientCannotRequestForAnotherPatient() {   // 2
        as("jmartel");
        assertEquals("access denied: a patient account can request appointments only for its own patient",
                message(() -> app.console.startAppointmentRequest("PT1")));
        assertEquals("access denied: a patient account can request appointments only for its own patient",
                message(() -> app.console.startAppointmentRequest("PT5")));
        assertEquals("start an appointment request first",
                message(() -> app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)));
        // a request started for PT4 cannot be submitted once another account works in this program
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        app.console.selectAppointmentRequestSlot("S0017");
        as("pouellet");
        assertEquals("start an appointment request first", message(() -> app.console.submitAppointmentRequest()),
                "switching user discards the unfinished request");
        assertEquals("free", ownedBy("S0017"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void administrativeStaffRequestOnBehalfOfAPatient() {   // 3
        assertFalse(app.console.requestsForOwnPatient());
        assertEquals("no patient with id ", message(() -> app.console.startAppointmentRequest(null)));
        assertEquals("no patient with id PT99", message(() -> app.console.startAppointmentRequest("PT99")));
        assertTrue(request(app, "PT1", "ST1", DEC_2, DEC_2, "S0018").startsWith(SUBMITTED));
        assertEquals("-|REQUESTED|PT1|HP1|S0018|2026-12-02|09:30|10:00|ST1|admin|-", row("WHERE p.patient_code = 'PT1'"));
        assertEquals(List.of("request appointment|admin|PT1"), app.rows("SELECT l.action || '|' || u.username || '|' "
                + "|| p.patient_code FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                + "JOIN patients p ON p.id = l.patient_id WHERE l.action = 'request appointment'"));
    }

    @Test
    void clinicAdministratorRequestsOnBehalfOfAPatient() {   // 4
        as("cadmin");
        app.console.requireAppointmentRequestAccess();
        assertTrue(request(app, "PT5", "ST1", DEC_2, DEC_2, "S0015").startsWith(SUBMITTED));
        assertEquals("-|REQUESTED|PT5|HP6|S0015|2026-12-02|09:00|09:30|ST1|cadmin|-", row("WHERE p.patient_code = 'PT5'"));
    }

    @Test
    void healthcareProfessionalIsDenied() {   // 5
        as("atremblay");
        assertEquals("access denied: a HEALTHCARE_PROFESSIONAL account cannot request appointments",
                message(() -> app.console.requireAppointmentRequestAccess()));
        assertEquals("access denied: a HEALTHCARE_PROFESSIONAL account cannot request appointments",
                message(() -> app.console.startAppointmentRequest("PT1")));
        assertEquals("start an appointment request first", message(() -> app.console.submitAppointmentRequest()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void patientSeesNoUnrelatedPatientData() {   // 6
        request(as("admin"), "PT1", "ST1", DEC_2, DEC_2, "S0018");
        as("jmartel");
        String summary = app.console.startAppointmentRequest(null);
        assertFalse(summary.contains("Lavoie"), summary);
        List<TimeSlot> slots = app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        assertFalse(ids(slots).contains("S0018"), "PT1's reserved slot is not proposed");
        for (TimeSlot ts : slots) {
            assertFalse(ts.toString().contains("PT1") || ts.toString().contains("Lavoie"), ts.toString());
        }
        assertEquals("slot S0018 is not in the proposed list for 2026-12-02 to 2026-12-02",
                message(() -> app.console.selectAppointmentRequestSlot("S0018")));
        assertTrue(message(() -> app.console.searchPatients("Lavoie")).startsWith("access denied"));
        assertTrue(message(() -> app.console.listPendingAppointments()).startsWith("access denied"));
        assertTrue(message(() -> app.console.getReferralsOf("PT1")).startsWith("access denied"));
        assertTrue(message(() -> app.console.getActiveAppointmentsOf("PT1")).startsWith("access denied"));
        app.console.cancelAppointmentRequest();
    }

    @Test
    void patientAccountWithoutItsPatientIsDenied() {   // authorization: account with no valid patient
        // PT5's account stays; its patient is removed from this program's registry only (not the database)
        as("pouellet");
        app.reg().patients().getAll().remove(app.reg().patients().find("PT5"));
        assertEquals("access denied: this patient account is not linked to a registered patient",
                message(() -> app.console.startAppointmentRequest(null)));
    }

    // ================================================================== request creation (7-20)

    @Test
    void validServiceDateAndSlotSelection() {   // 7
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("search for slots first", message(() -> app.console.selectAppointmentRequestSlot("S0017")));
        // a range that starts in the past is searched from today on (today's slots count, as in UC1)
        assertEquals(List.of("S0009", "S0010", "S0017", "S0015", "S0018"),
                ids(app.console.searchAppointmentRequestSlots(" ST1 ", LocalDate.of(2026, 11, 1), DEC_2)));
        assertTrue(app.console.selectAppointmentRequestSlot("s0017").contains("Professional: Dr. Amélie Tremblay"));
        assertSame(Appointment.class, app.reg().timeSlots().find("S0017").getOccupant().getClass());
        // another selection replaces the first; a new search releases it
        app.console.selectAppointmentRequestSlot("S0018");
        assertEquals("free", ownedBy("S0017"));
        assertTrue(app.reg().timeSlots().find("S0017").isAvailable());
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        assertEquals("free", ownedBy("S0018"));
        // abandoning before submission releases only the in-memory selection; nothing was stored
        app.console.selectAppointmentRequestSlot("S0015");
        app.console.cancelAppointmentRequest();
        assertEquals("free", ownedBy("S0015"));
        assertEquals("start an appointment request first", message(() -> app.console.submitAppointmentRequest()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'request appointment'"));
    }

    @Test
    void invalidDateRangeIsRefused() {   // 8
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("the from date is after the to date",
                message(() -> app.console.searchAppointmentRequestSlots("ST1", Ward.DEC_3, DEC_2)));
        assertEquals("both dates are required", message(() -> app.console.searchAppointmentRequestSlots("ST1", null, DEC_2)));
        assertEquals("both dates are required", message(() -> app.console.searchAppointmentRequestSlots("ST1", DEC_2, null)));
        assertEquals("select a time slot first", message(() -> app.console.submitAppointmentRequest()));
    }

    @Test
    void pastDateRangeIsRefused() {   // 9
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("the date range ends on 2026-11-29, which is past", message(() ->
                app.console.searchAppointmentRequestSlots("ST1", LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 29))));
        // the earlier November slots of the sample (S0001, S0002) are never proposed
        assertEquals(List.of("S0009", "S0010"), ids(app.console.searchAppointmentRequestSlots("ST1",
                LocalDate.of(2026, 11, 2), Clinic.NOV_30)));
    }

    @Test
    void unsupportedServiceOrProfessionalIsRefused() {   // 10
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("no service type with id ST9", message(() -> app.console.searchAppointmentRequestSlots("ST9", DEC_2, DEC_2)));
        assertEquals("no service type with id ", message(() -> app.console.searchAppointmentRequestSlots(" ", DEC_2, DEC_2)));
        // ST3 is provided by HP3 only: the ST1 slots of HP1 and HP6 are not proposed nor accepted
        assertEquals(List.of("S0019"), ids(app.console.searchAppointmentRequestSlots("ST3", DEC_2, DEC_2)));
        assertEquals("slot S0017 is not in the proposed list for 2026-12-02 to 2026-12-02",
                message(() -> app.console.selectAppointmentRequestSlot("S0017")));
    }

    @Test
    void invalidSlotIdIsRefused() {   // 11
        as("jmartel");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        assertEquals("no time slot with id S9999", message(() -> app.console.selectAppointmentRequestSlot("S9999")));
        assertEquals("no time slot with id ", message(() -> app.console.selectAppointmentRequestSlot("")));
        assertEquals("select a time slot first", message(() -> app.console.submitAppointmentRequest()));
    }

    @Test
    void slotNotInTheProposedListIsRefused() {   // 12
        as("jmartel");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        assertEquals("slot S0010 is not in the proposed list for 2026-12-02 to 2026-12-02",
                message(() -> app.console.selectAppointmentRequestSlot("S0010")), "a slot of another date");
        // the proposals of the last search only
        app.console.searchAppointmentRequestSlots("ST1", Clinic.NOV_30, Clinic.NOV_30);
        assertEquals("slot S0017 is not in the proposed list for 2026-11-30 to 2026-11-30",
                message(() -> app.console.selectAppointmentRequestSlot("S0017")));
    }

    @Test
    void missingRequiredReferralIsRefused() {   // 13
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("Cardiology consultation requires a referral and patient PT4 has no valid referral for it",
                message(() -> app.console.searchAppointmentRequestSlots("ST2", DEC_2, Ward.DEC_4)));
        // another patient's referral is not used
        as("admin");
        app.console.recordExternalReferral(Desk.fromBergeron("PT5", "Cardiology", null));
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("Cardiology consultation requires a referral and patient PT4 has no valid referral for it",
                message(() -> app.console.searchAppointmentRequestSlots("ST2", DEC_2, Ward.DEC_4)));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void validRequiredReferralIsLinkedButNotScheduledUntilConfirmation() {   // 14
        app.console.recordExternalReferral(Desk.fromBergeron("PT4", "Cardiology", null));
        String referral = app.rows("SELECT referral_number FROM referrals").get(0);
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals(List.of("S0016"), ids(app.console.searchAppointmentRequestSlots("ST2", DEC_2, Ward.DEC_4)));
        assertTrue(app.console.selectAppointmentRequestSlot("S0016").contains("Referral: " + referral));
        assertEquals(List.of("OPEN"), app.rows("SELECT status FROM referrals"), "a selection does not change the referral");
        assertTrue(app.console.submitAppointmentRequest().endsWith("\n  Referral: " + referral));
        assertEquals("-|REQUESTED|PT4|HP7|S0016|2026-12-03|10:00|11:00|ST2|jmartel|" + referral, row(""));
        assertEquals(List.of("OPEN"), app.rows("SELECT status FROM referrals"), "a request does not schedule the referral");
        assertEquals(ReferralStatus.OPEN, app.reg().patients().find("PT4").getReferrals().get(0).getStatus());

        app = Ward.restart(app, "admin");
        assertTrue(selectPendingOf(app, "PT4").contains("Referral: " + referral));
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00001 confirmed"));
        assertEquals(List.of("SCHEDULED"), app.rows("SELECT status FROM referrals"));
        assertEquals("A00001|CONFIRMED|PT4|HP7|S0016|2026-12-03|10:00|11:00|ST2|jmartel|" + referral, row(""));
    }

    @Test
    void noSlotOffersTheWaitingListOnlyByExplicitChoice() {   // 15
        as("jmartel");
        app.console.startAppointmentRequest(null);
        assertEquals("no slots available", message(() -> app.console.searchAppointmentRequestSlots("ST1", Ward.DEC_4, Ward.DEC_4)));
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries"), "nothing is placed automatically");
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"), "no invalid appointment");
        // a patient is placed with ROUTINE priority only, for itself
        assertEquals("only administrative staff set the priority; a patient's request is ROUTINE",
                message(() -> app.console.addRequestToWaitingList("Earlier please", Priority.URGENT, null)));
        WaitingListEntry w = app.console.addRequestToWaitingList("Earlier please", null, null);
        assertEquals(Priority.ROUTINE, w.getPriority());
        assertEquals(List.of("PT4|ROUTINE|WAITING|2026-12-04|2026-12-04|ST1|jmartel"), app.rows("SELECT p.patient_code "
                + "|| '|' || w.priority || '|' || w.status || '|' || w.from_date || '|' || w.to_date "
                + "|| '|' || s.service_code || '|' || u.username FROM waiting_list_entries w JOIN patients p ON p.id = w.patient_id "
                + "JOIN service_types s ON s.id = w.requested_service_type_id JOIN user_accounts u ON u.id = w.added_by_user_id"));
        assertEquals("start an appointment request first",
                message(() -> app.console.addRequestToWaitingList("again", null, null)), "the request was discarded");
        // without an empty search, no placement
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        assertTrue(message(() -> app.console.addRequestToWaitingList("x", null, null)).startsWith(
                "a waiting list placement is offered only when no slot was found"));
        // staff keep the priority rules
        as("admin");
        app.console.startAppointmentRequest("PT5");
        assertEquals("no slots available", message(() -> app.console.searchAppointmentRequestSlots("ST1", Ward.DEC_4, Ward.DEC_4)));
        assertEquals("the priority is required (URGENT, HIGH or ROUTINE)",
                message(() -> app.console.addRequestToWaitingList("Pain", null, null)));
    }

    @Test
    void staffPlaceAPatientOnTheWaitingListWithTheirPriority() {   // 15 (staff)
        app.console.startAppointmentRequest("PT5");
        assertEquals("no slots available", message(() -> app.console.searchAppointmentRequestSlots("ST1", Ward.DEC_4, Ward.DEC_4)));
        WaitingListEntry w = app.console.addRequestToWaitingList("Pain", Priority.HIGH, "HP1");
        assertEquals(Priority.HIGH, w.getPriority());
        assertEquals(List.of("PT5|HIGH|HP1|admin"), app.rows("SELECT p.patient_code || '|' || w.priority || '|' "
                + "|| h.professional_code || '|' || u.username FROM waiting_list_entries w JOIN patients p ON p.id = w.patient_id "
                + "JOIN healthcare_professionals h ON h.id = w.requested_professional_id "
                + "JOIN user_accounts u ON u.id = w.added_by_user_id"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void requestIsStoredRequestedWithANullNumberAndUsesNoNumber() {   // 16, 17
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        assertEquals(List.of("REQUESTED|null"), app.rows("SELECT status, appointment_number FROM appointments"));
        Appointment a = app.reg().timeSlots().find("S0017").getOccupant();
        assertNull(a.getAppointmentNumber());
        assertTrue(a.isPendingRequest());
        assertTrue(a.hasReservedSlot());
        assertEquals("2026-12-02 to 2026-12-02", a.getPreferredTimeFrame());
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments WHERE preferred_time_frame = '2026-12-02 to 2026-12-02'"));
        // 17: the next immediate booking (UC1) gets A00001, not A00002
        as("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", DEC_2, "S0018"));
        app = Ward.restart(app, "admin");
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", DEC_2, "S0015"));
    }

    @Test
    void reservedSlotIsUnavailableToAnyOtherBooking() {   // 18
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        // UC1: not proposed, and refused if given
        app.console.startNewBooking("PT1");
        assertFalse(ids(app.console.specifyService("ST1", DEC_2, DEC_2)).contains("S0017"));
        assertEquals("slot S0017 is not in the proposed list for 2026-12-02 to 2026-12-02",
                message(() -> app.console.selectTimeSlot("S0017")));
        app.console.cancelBooking();
        // another request
        app.console.startAppointmentRequest("PT5");
        assertFalse(ids(app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)).contains("S0017"));
        app.console.cancelAppointmentRequest();
        // availability search (UC4) shows it as not bookable
        assertFalse(ids(app.console.searchAvailability(new ats.domain.AvailabilityCriteria(
                app.reg().serviceTypes().find("ST1"), null, null), DEC_2, DEC_2)).contains("S0017"));
        // after a restart too
        app = Ward.restart(app, "admin");
        app.console.startNewBooking("PT1");
        assertFalse(ids(app.console.specifyService("ST1", DEC_2, DEC_2)).contains("S0017"));
        app.console.cancelBooking();
    }

    @Test
    void pendingRequestConsumesResourceCapacity() {   // 19
        examRoom(1);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        assertEquals(List.of("S0017|Exam room"), app.rows("SELECT t.slot_code || '|' || r.name FROM appointment_resources ar "
                + "JOIN appointments a ON a.id = ar.appointment_id JOIN time_slots t ON t.id = a.time_slot_id "
                + "JOIN resources r ON r.id = ar.resource_id"));
        // HP6's 09:00 slot needs the only exam room: no longer bookable, neither by UC1 nor by a request
        as("admin");
        app.console.startNewBooking("PT1");
        assertEquals(List.of("S0018"), ids(app.console.specifyService("ST1", DEC_2, DEC_2)));
        app.console.cancelBooking();
        app = Ward.restart(app, "pouellet");
        app.console.startAppointmentRequest(null);
        assertEquals(List.of("S0018"), ids(app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)));
        app.console.cancelAppointmentRequest();
    }

    @Test
    void requestSurvivesARestart() {   // 20
        app.console.recordExternalReferral(Desk.fromBergeron("PT4", "Cardiology", null));
        examRoom(1);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        app = Ward.restart(app, "admin");
        TimeSlot s17 = app.reg().timeSlots().find("S0017");
        Appointment a = s17.getOccupant();
        assertNotNull(a);
        assertFalse(s17.isAvailable());
        assertTrue(a.isPendingRequest());
        assertTrue(a.hasReservedSlot());
        assertEquals("HP1", a.getProfessional().getId());
        assertEquals("jmartel", a.getBookedBy().getUsername());
        assertEquals(1, a.getResources().size());
        assertTrue(a.pendingDescription().contains("reserved slot S0017 2026-12-02 09:00-09:30 with Amélie Tremblay"),
                a.pendingDescription());
        assertEquals(List.of(a), app.console.listPendingAppointments());
    }

    // ================================================================== staff decisions (21-30)

    @Test
    void staffConfirmTheReservedSlotOnTheSameRow() {   // 21, 22, 23
        examRoom(2);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        long id = app.count("SELECT id FROM appointments");
        as("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", DEC_2, "S0015"));
        assertEquals(2, allocations());

        String details = selectPendingOf(app, "PT4");
        assertTrue(details.contains("Reserved slot: S0017 2026-12-02 09:00-09:30 with Dr. Amélie Tremblay (Main Clinic)"),
                details);
        assertTrue(details.contains("This slot is already reserved for this request"), details);
        // no other slot is searched or chosen for it
        assertEquals("this request already holds slot S0017; confirm the reserved slot or reject the request",
                message(() -> app.console.searchSlotsForPending()));
        assertEquals("this request already holds slot S0017; confirm the reserved slot or reject the request",
                message(() -> app.console.selectSlotForPending("S0018")));

        String done = app.console.confirmPendingAppointment();
        assertTrue(done.startsWith("Appointment A00002 confirmed (the reserved slot was kept)."), done);
        assertEquals("A00002|CONFIRMED|PT4|HP1|S0017|2026-12-02|09:00|09:30|ST1|jmartel|-",
                row("WHERE p.patient_code = 'PT4'"));
        assertEquals(id, app.count("SELECT id FROM appointments WHERE appointment_number = 'A00002'"), "same row");
        assertEquals(2, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(2, allocations(), "23: no allocation was inserted again");
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointment_resources WHERE appointment_id = " + id));
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'confirm pending appointment'"));
        assertTrue(app.console.listPendingAppointments().isEmpty());
        // 22: the next number continues after a restart
        app = Ward.restart(app, "admin");
        assertEquals(AppointmentStatus.CONFIRMED, app.reg().appointments().find("A00002").getStatus());
        assertEquals("A00003", Ward.book(app, "PT2", "ST1", DEC_2, "S0018"));
    }

    @Test
    void numberAtConfirmationFollowsNumbersStoredByAnotherProgram() {   // 22
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        other = Clinic.open(file);
        assertEquals("A00001", Ward.book(other, "PT1", "ST1", DEC_2, "S0018"));
        as("admin");
        selectPendingOf(app, "PT4");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00002 confirmed"));
    }

    @Test
    void rejectionFreesTheSlotAndTheResourcesAndUsesNoNumber() {   // 24, 25
        examRoom(1);
        app.console.recordExternalReferral(Desk.fromBergeron("PT4", "Cardiology", null));
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        long id = app.count("SELECT id FROM appointments");
        as("admin");
        selectPendingOf(app, "PT4");
        assertTrue(app.console.rejectPendingAppointment().contains("CANCELLED"));
        assertEquals("-|CANCELLED|PT4|HP1|-|2026-12-02|09:00|09:30|ST1|jmartel|-", row("WHERE a.id = " + id),
                "history kept, slot freed, no number");
        assertEquals(0, allocations(), "25: capacity released");
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'reject pending appointment'"));
        assertEquals(List.of("OPEN"), app.rows("SELECT status FROM referrals"));
        assertEquals("free", ownedBy("S0017"));
        // a later booking uses the freed slot and the freed room (HP6 09:00 is bookable again too)
        app.console.startNewBooking("PT1");
        assertEquals(List.of("S0017", "S0015", "S0018"), ids(app.console.specifyService("ST1", DEC_2, DEC_2)));
        app.console.cancelBooking();
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", DEC_2, "S0017"));
        app = Ward.restart(app, "admin");
        assertEquals("PT1/CONFIRMED", ownedBy("S0017"));
    }

    @Test
    void backKeepsThePersistedReservation() {   // 26
        examRoom(1);
        app.console.recordExternalReferral(Desk.fromBergeron("PT4", "Cardiology", null));
        as("jmartel");
        request(app, null, "ST2", DEC_2, Ward.DEC_4, "S0016");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        String before = app.rows(ROW + "ORDER BY a.id").toString();
        as("admin");
        for (int i = 0; i < 2; i++) {
            selectPendingOf(app, "PT4");
            app.console.cancelPendingSelection();                    // Back
            app.console.listPendingAppointments();                   // listing again also leaves the selection
            app.console.selectPendingAppointment(1 + i);
            app.console.cancelPendingSelection();
        }
        app.console.switchUser("admin");                             // clears every workflow of the session
        assertEquals(before, app.rows(ROW + "ORDER BY a.id").toString());
        assertEquals(1, allocations());
        assertEquals("PT4/REQUESTED", ownedBy("S0016"));
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
        Appointment a = app.reg().timeSlots().find("S0017").getOccupant();
        assertEquals(1, a.getResources().size());
        assertEquals(1, app.reg().patients().find("PT4").getReferrals().get(0).getAppointments().size());
        // nothing else can take it
        app.console.startNewBooking("PT1");
        assertEquals(List.of("S0018"), ids(app.console.specifyService("ST1", DEC_2, DEC_2)));
        app.console.cancelBooking();
    }

    @Test
    void backAfterARestartAlsoKeepsTheReservation() {   // 27
        examRoom(1);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        String before = app.rows(ROW).toString();
        app = Ward.restart(app, "admin");
        selectPendingOf(app, "PT4");
        app.console.cancelPendingSelection();
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
        app = Ward.restart(app, "admin");
        assertEquals(before, app.rows(ROW).toString());
        assertEquals(1, allocations());
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
        selectPendingOf(app, "PT4");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00001 confirmed"));
        assertEquals(1, allocations());
    }

    @Test
    void slotlessFollowUpStillConfirmsWithASearchedSlot() {   // 28
        examRoom(2);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        // a CO12 follow-up of a consultation today (S0010, HP1 2026-11-30 09:30)
        as("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Clinic.NOV_30, "S0010"));
        Clinic.arrive(app, "PT1", "A00001");
        as("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Cough");
        app.console.requestFollowUp("ST1", "2026-12-02 to 2026-12-02");
        app.console.endConsultation(null);
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED' AND time_slot_id IS NULL"),
                "the follow-up has no slot at creation");
        as("admin");
        assertEquals(2, app.console.listPendingAppointments().size());
        selectPendingOf(app, "PT1");
        assertEquals(List.of("S0015", "S0018"), ids(app.console.searchSlotsForPending()));
        app.console.selectSlotForPending("S0018");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00002 confirmed."));
        assertEquals("A00002|CONFIRMED|PT1|HP1|S0018|2026-12-02|09:30|10:00|ST1|atremblay|-",
                row("WHERE a.follow_up_of_consultation_id IS NOT NULL"));
        assertEquals(3, allocations(), "A00001, the request's own room, and the follow-up's room taken at confirmation");
        selectPendingOf(app, "PT4");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00003 confirmed"));
        assertEquals(3, allocations());
    }

    @Test
    void rejectedRequestCannotBeConfirmedLater() {   // 29
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        List<Appointment> pending = app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.rejectPendingAppointment();
        assertEquals("list the pending appointment requests first",
                message(() -> app.console.selectPendingAppointment(1)), "the decision closed the list");
        assertEquals("select a pending appointment request first", message(() -> app.console.confirmPendingAppointment()));
        assertTrue(app.console.listPendingAppointments().isEmpty());
        assertEquals(AppointmentStatus.CANCELLED, pending.get(0).getStatus());
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments WHERE appointment_number IS NOT NULL"));
    }

    @Test
    void confirmedRequestCannotBeConfirmedTwice() {   // 30
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        app.console.confirmPendingAppointment();
        assertEquals("select a pending appointment request first", message(() -> app.console.confirmPendingAppointment()));
        assertEquals("list the pending appointment requests first", message(() -> app.console.selectPendingAppointment(1)));
        assertTrue(app.console.listPendingAppointments().isEmpty());
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'confirm pending appointment'"));
        assertEquals(List.of("A00001|CONFIRMED"), app.rows("SELECT appointment_number || '|' || status FROM appointments"));
    }

    // ================================================================== concurrency and rollback (31-39)

    @Test
    void twoProgramsRequestTheSameSlot() {   // 31
        other = Clinic.open(file);
        other.console.switchUser("pouellet");
        as("jmartel");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        app.console.selectAppointmentRequestSlot("S0017");
        other.console.startAppointmentRequest(null);
        other.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        other.console.selectAppointmentRequestSlot("S0017");
        assertTrue(other.console.submitAppointmentRequest().startsWith(SUBMITTED));
        assertEquals("slot no longer available", message(() -> app.console.submitAppointmentRequest()));
        // nothing of PT4 was stored; this program reloaded and now sees PT5's reservation
        assertEquals(List.of("PT5"), app.rows("SELECT p.patient_code FROM appointments a JOIN patients p ON p.id = a.patient_id"));
        assertEquals("PT5/REQUESTED", ownedBy("S0017"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries l JOIN patients p ON p.id = l.patient_id "
                + "WHERE p.patient_code = 'PT4' AND l.action = 'request appointment'"));
        // a UC1 booking is refused the same way when another program's request took the slot first
        as("admin");
        app.console.startNewBooking("PT1");
        app.console.specifyService("ST1", DEC_2, DEC_2);
        app.console.selectTimeSlot("S0018");
        other.console.switchUser("admin");
        other.console.startAppointmentRequest("PT2");
        other.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        other.console.selectAppointmentRequestSlot("S0018");
        other.console.submitAppointmentRequest();
        assertEquals("slot no longer available", message(() -> app.console.confirmAppointment()));
    }

    @Test
    void anotherProgramConfirmsOrRejectsTheRequestFirst() {   // 32
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        request(app, null, "ST1", DEC_2, DEC_2, "S0018");
        as("admin");
        other = Clinic.open(file);
        // this program selects both; the other confirms the first and rejects the second
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        other.console.listPendingAppointments();
        other.console.selectPendingAppointment(1);
        assertTrue(other.console.confirmPendingAppointment().startsWith("Appointment A00001 confirmed"));
        assertEquals("this appointment request was confirmed, rejected or changed in another session; the data was "
                + "reloaded", message(() -> app.console.confirmPendingAppointment()));
        assertEquals(List.of("A00001|CONFIRMED"), app.rows("SELECT appointment_number || '|' || status FROM appointments "
                + "WHERE time_slot_id = (SELECT id FROM time_slots WHERE slot_code = 'S0017')"));
        assertEquals(1, app.console.listPendingAppointments().size(), "reloaded: one request is left");

        app.console.selectPendingAppointment(1);
        other.console.listPendingAppointments();
        other.console.selectPendingAppointment(1);
        other.console.rejectPendingAppointment();
        assertEquals("this appointment request was confirmed, rejected or changed in another session; the data was "
                + "reloaded", message(() -> app.console.confirmPendingAppointment()));
        assertTrue(app.console.listPendingAppointments().isEmpty());
        assertEquals("free", ownedBy("S0018"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments WHERE appointment_number = 'A00002'"));
    }

    @Test
    void staleRequestRefusesConflictingChanges() {   // 33
        examRoom(2);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        other = Clinic.open(file);
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        // the other program rejects it, and PT5 requests the freed slot there: same slot, another row
        other.console.listPendingAppointments();
        other.console.selectPendingAppointment(1);
        other.console.rejectPendingAppointment();
        request(other, "PT5", "ST1", DEC_2, DEC_2, "S0017");
        String stored = app.rows(ROW + "ORDER BY a.id").toString();
        // this program's stale request is refused: no confirmation, and its rejection does not free PT5's slot
        assertEquals("this appointment request was confirmed, rejected or changed in another session; the data was "
                + "reloaded", message(() -> app.console.confirmPendingAppointment()));
        assertEquals(stored, app.rows(ROW + "ORDER BY a.id").toString());
        // stale rejection: select again (reloaded), the other program confirms, then this one rejects
        app.console.listPendingAppointments();
        app.console.selectPendingAppointment(1);
        other.console.listPendingAppointments();
        other.console.selectPendingAppointment(1);
        other.console.confirmPendingAppointment();
        stored = app.rows(ROW + "ORDER BY a.id").toString();
        assertEquals("this appointment request was already confirmed or rejected in another session",
                message(() -> app.console.rejectPendingAppointment()));
        assertEquals(stored, app.rows(ROW + "ORDER BY a.id").toString());
        assertEquals(1, allocations(), "PT5's allocation only (PT4's was released by the rejection)");
        // a stale allocation set is refused: the stored allocations of a request differ from memory
        request(other, "PT1", "ST1", DEC_2, DEC_2, "S0018");
        app = Ward.restart(app, "admin");
        selectPendingOf(app, "PT1");
        Clinic.exec(file, "DELETE FROM appointment_resources WHERE appointment_id = (SELECT id FROM appointments "
                + "WHERE time_slot_id = (SELECT id FROM time_slots WHERE slot_code = 'S0018'))");
        assertEquals("the resources of this request were changed in another session; the data was reloaded",
                message(() -> app.console.confirmPendingAppointment()));
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED'"));
        // the program that refused the stale write reloaded: the request is shown without its old room
        selectPendingOf(app, "PT1");
        assertEquals(0, app.reg().timeSlots().find("S0018").getOccupant().getResources().size());
        app.console.cancelPendingSelection();
    }

    @Test
    void failedAppointmentInsertionRollsBack() {   // 34
        as("jmartel");
        Clinic.failOn(file, "BEFORE INSERT ON appointments");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        app.console.selectAppointmentRequestSlot("S0017");
        assertThrows(PersistenceException.class, () -> app.console.submitAppointmentRequest());
        Clinic.dropTrigger(file);
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'request appointment'"));
        assertEquals("free", ownedBy("S0017"), "memory reloaded: the slot is free again");
        assertEquals("start an appointment request first", message(() -> app.console.submitAppointmentRequest()));
        assertTrue(request(app, null, "ST1", DEC_2, DEC_2, "S0017").startsWith(SUBMITTED));
    }

    @Test
    void failedResourceAllocationRollsBack() {   // 35
        examRoom(1);
        as("jmartel");
        Clinic.failOn(file, "BEFORE INSERT ON appointment_resources");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        app.console.selectAppointmentRequestSlot("S0017");
        assertThrows(PersistenceException.class, () -> app.console.submitAppointmentRequest());
        Clinic.dropTrigger(file);
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(0, allocations());
        assertEquals("free", ownedBy("S0017"));
        // the room is free again in memory: HP6's 09:00 slot is proposed
        app.console.startAppointmentRequest(null);
        assertEquals(List.of("S0017", "S0015", "S0018"), ids(app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)));
        app.console.cancelAppointmentRequest();
    }

    @Test
    void failedActivityLogInsertionRollsBack() {   // 36
        app.console.recordExternalReferral(Desk.fromBergeron("PT4", "Cardiology", null));
        as("jmartel");
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST2", DEC_2, Ward.DEC_4);
        app.console.selectAppointmentRequestSlot("S0016");
        assertThrows(PersistenceException.class, () -> app.console.submitAppointmentRequest());
        Clinic.dropTrigger(file);
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(List.of("OPEN"), app.rows("SELECT status FROM referrals"));
        assertEquals("free", ownedBy("S0016"));
        assertTrue(app.reg().patients().find("PT4").getReferrals().get(0).getAppointments().isEmpty());
    }

    @Test
    void failedConfirmationRestoresTheRequestedState() {   // 37
        examRoom(1);
        app.console.recordExternalReferral(Desk.fromBergeron("PT4", "Cardiology", null));
        as("jmartel");
        request(app, null, "ST2", DEC_2, Ward.DEC_4, "S0016");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        String before = app.rows(ROW + "ORDER BY a.id").toString();
        as("admin");
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        for (String slot : List.of("S0016", "S0017")) {
            List<Appointment> pending = app.console.listPendingAppointments();
            int position = 1;
            while (!pending.get(position - 1).getTimeSlot().getId().equals(slot)) {
                position++;
            }
            app.console.selectPendingAppointment(position);
            assertThrows(PersistenceException.class, () -> app.console.confirmPendingAppointment());
            assertEquals("PT4/REQUESTED", ownedBy(slot), "reloaded: still requested and reserved");
        }
        Clinic.dropTrigger(file);
        assertEquals(before, app.rows(ROW + "ORDER BY a.id").toString());
        assertEquals(List.of("OPEN"), app.rows("SELECT status FROM referrals"));
        assertEquals(1, allocations());
        assertEquals(ReferralStatus.OPEN, app.reg().patients().find("PT4").getReferrals().get(0).getStatus());
        // the number the failure would have used is used by the next confirmation
        selectPendingOf(app, "PT4");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00001 confirmed"));
    }

    @Test
    void failedRejectionKeepsTheReservation() {   // 38
        examRoom(1);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        String before = app.rows(ROW).toString();
        as("admin");
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        selectPendingOf(app, "PT4");
        assertThrows(PersistenceException.class, () -> app.console.rejectPendingAppointment());
        Clinic.dropTrigger(file);
        assertEquals(before, app.rows(ROW).toString());
        assertEquals(1, allocations());
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
        assertEquals(1, app.reg().timeSlots().find("S0017").getOccupant().getResources().size());
        app.console.startNewBooking("PT1");
        assertEquals(List.of("S0018"), ids(app.console.specifyService("ST1", DEC_2, DEC_2)));
        app.console.cancelBooking();
    }

    @Test
    void restartAfterFailedOperationsIsConsistent() {   // 39
        examRoom(1);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        Clinic.failOn(file, "BEFORE INSERT ON appointments");
        app.console.startAppointmentRequest(null);
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        app.console.selectAppointmentRequestSlot("S0018");
        assertThrows(PersistenceException.class, () -> app.console.submitAppointmentRequest());
        Clinic.dropTrigger(file);
        as("admin");
        Clinic.failOn(file, "BEFORE UPDATE ON appointments");
        selectPendingOf(app, "PT4");
        assertThrows(PersistenceException.class, () -> app.console.confirmPendingAppointment());
        selectPendingOf(app, "PT4");
        assertThrows(PersistenceException.class, () -> app.console.rejectPendingAppointment());
        Clinic.dropTrigger(file);
        app = Ward.restart(app, "admin");
        assertEquals(List.of("-|REQUESTED|PT4|HP1|S0017|2026-12-02|09:00|09:30|ST1|jmartel|-"), app.rows(ROW));
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
        assertEquals("free", ownedBy("S0018"));
        assertEquals(1, allocations());
        selectPendingOf(app, "PT4");
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00001 confirmed"));
        assertEquals("A00002", Ward.book(app, "PT1", "ST1", DEC_2, "S0018"));
    }

    // ================================================================== compatibility (40-45)

    @Test
    void immediateBookingIsUnchanged() {   // 40
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", DEC_2, "S0018"));
        assertEquals(List.of("A00001|CONFIRMED|PT1|HP1|S0018|2026-12-02|09:30|10:00|ST1|admin|-"),
                app.rows(ROW + "WHERE a.appointment_number IS NOT NULL"));
        // the unfinished UC1 booking is not a pending request, and a request does not appear as a booking
        app.console.startNewBooking("PT2");
        assertEquals(1, app.console.listPendingAppointments().size());
        // a patient account still cannot use UC1
        as("jmartel");
        assertEquals("access denied: only administrative staff can book appointments",
                message(() -> app.console.startNewBooking("PT4")));
    }

    @Test
    void cancellationAndReschedulingAreUnchanged() {   // 41
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        assertEquals("A00001", Ward.book(app, "PT4", "ST1", DEC_2, "S0018"));
        // the request has no number: not listed for cancellation or rescheduling
        assertEquals(List.of("A00001"), app.console.getActiveAppointmentsOf("PT4").stream()
                .map(Appointment::getAppointmentNumber).toList());
        // rescheduling cannot move to the reserved slot
        app.console.startReschedule("A00001");
        assertEquals(List.of("S0015"), ids(app.console.searchRescheduleSlots(DEC_2, DEC_2)));
        app.console.cancelReschedule();
        app.console.cancelAppointment("A00001");
        assertEquals("free", ownedBy("S0018"));
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
        assertEquals(List.of("CANCELLED", "REQUESTED"), app.rows("SELECT status FROM appointments ORDER BY status"));
    }

    @Test
    void telephoneOffersAreUnaffected() {   // 42
        long entry = Ward.place(app, "PT2", null, "Family Medicine", "ST1", DEC_2, DEC_2, Priority.HIGH, LocalTime.of(8, 0));
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", DEC_2, "S0018"));
        app.console.cancelAppointment("A00001");
        app.console.offerAppointment(entry, "S0018");
        assertEquals("OFFERED|S0018|-", Ward.status(app, entry));
        // a request neither proposes nor reserves the offered slot, for another patient or for PT2 itself
        app = Ward.restart(app, "jmartel");
        app.console.startAppointmentRequest(null);
        assertFalse(ids(app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)).contains("S0018"));
        assertEquals("slot S0018 is not in the proposed list for 2026-12-02 to 2026-12-02",
                message(() -> app.console.selectAppointmentRequestSlot("S0018")));
        app.console.cancelAppointmentRequest();
        as("admin");
        app.console.startAppointmentRequest("PT2");
        assertFalse(ids(app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2)).contains("S0018"));
        app.console.cancelAppointmentRequest();
        // the offer is still accepted through UC1
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", DEC_2, "S0018"));
        assertEquals("SCHEDULED|-|A00002", Ward.status(app, entry));
        // a rejected request does not open a CO30 offer (only cancellation or reschedule do)
        app.console.startAppointmentRequest("PT5");
        app.console.searchAppointmentRequestSlots("ST1", DEC_2, DEC_2);
        app.console.selectAppointmentRequestSlot("S0017");
        app.console.submitAppointmentRequest();
        selectPendingOf(app, "PT5");
        app.console.rejectPendingAppointment();
        assertFalse(app.console.isFreedInThisSession("S0017"));
        assertTrue(message(() -> app.console.offerAppointment(entry, "S0017")).length() > 0);
    }

    @Test
    void pendingRequestForTodayIsNotInTheArrivalOrTheProfessionalsDay() {   // 40 (arrival and UC2 unchanged)
        as("jmartel");
        request(app, null, "ST1", Clinic.NOV_30, Clinic.NOV_30, "S0010");
        as("admin");
        assertEquals("PT4 has no appointment today (2026-11-30)", message(() -> app.console.findTodaysAppointments("PT4")));
        as("atremblay");
        assertTrue(app.console.getMyAppointmentsToday().isEmpty());
        as("admin");
        selectPendingOf(app, "PT4");
        app.console.confirmPendingAppointment();
        assertEquals(List.of("A00001"), app.console.findTodaysAppointments("PT4").stream()
                .map(Appointment::getAppointmentNumber).toList());
        app.console.registerArrival("A00001");
        as("atremblay");
        assertEquals(List.of("A00001"), app.console.getMyAppointmentsToday().stream()
                .map(Appointment::getAppointmentNumber).toList());
    }

    @Test
    void calendarExportExcludesRequestedAppointments() {   // 43
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        Path out = tmp.resolve("hp1.ics");
        assertEquals(0, app.console.exportCalendar(CalendarExportSelection.byProfessional("HP1"), null, out.toString(),
                false).exported());
        assertEquals(0, app.console.exportCalendar(CalendarExportSelection.byPatient("PT4"), null, out.toString(),
                true).exported());
        selectPendingOf(app, "PT4");
        app.console.confirmPendingAppointment();
        assertEquals(1, app.console.exportCalendar(CalendarExportSelection.byProfessional("HP1"), null, out.toString(),
                true).exported());
    }

    @Test
    void professionalOverlapChecksAreUnchanged() {   // 44
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        as("admin");
        app.console.startAvailability("HP1");
        Console.Preview preview = app.console.specifyAvailability("Main Clinic", DEC_2, DEC_2, ats.domain.Repetition.DAILY,
                java.util.Set.of(), null, LocalTime.of(9, 0), LocalTime.of(9, 30), 30);
        assertEquals(1, preview.overlapping().size(), "the reserved slot's period overlaps as any slot does");
        assertEquals(0, app.console.confirmAvailability(), "the overlapping period is skipped");
        assertEquals(19, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals("PT4/REQUESTED", ownedBy("S0017"));
    }

    @Test
    void resourceRequirementsAreUnchanged() {   // 45
        examRoom(1);
        as("jmartel");
        request(app, null, "ST1", DEC_2, DEC_2, "S0017");
        // D-09: a requirement that would overload the stored bookings is refused; the request counts
        as("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", DEC_2, "S0018"));
        as("cadmin");
        app.console.addResource("Nurse", ResourceType.HUMAN_ROLE, 1, null);
        app.console.defineResourceRequirement("ST1", "Nurse", 1);   // 09:00 and 09:30 do not overlap
        assertEquals(List.of("ST1|Exam room|1", "ST1|Nurse|1"), app.rows("SELECT s.service_code || '|' || r.name || '|' "
                + "|| rr.quantity_needed FROM resource_requirements rr JOIN service_types s ON s.id = rr.service_type_id "
                + "JOIN resources r ON r.id = rr.resource_id ORDER BY r.name"));
        // allocations are not retroactive: the request keeps the resources it was stored with
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointment_resources ar JOIN appointments a "
                + "ON a.id = ar.appointment_id WHERE a.status = 'REQUESTED'"));
        app = Ward.restart(app, "admin");
        selectPendingOf(app, "PT4");
        // the requirement changed after the request was loaded in no other program: confirmation proceeds
        assertTrue(app.console.confirmPendingAppointment().startsWith("Appointment A00002 confirmed"));
    }
}
