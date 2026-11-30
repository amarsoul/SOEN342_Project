package ats.controller;

import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.Priority;
import ats.domain.ReferralStatus;
import ats.domain.TimeSlot;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO29 Cancel Appointment and Identify Eligible Waitlisted Patients: the appointment is kept as
// Cancelled with its history, its slot is freed, its capacity released; the eligible Waiting entries are
// matched and ranked exactly as CO29 says; stale and failed cancellations change nothing.
class CancelAppointmentTest {

    private static final String APPOINTMENT = "SELECT a.appointment_number || '|' || a.status || '|' "
            + "|| COALESCE(t.slot_code, '-') || '|' || COALESCE(h.professional_code, '-') || '|' "
            + "|| COALESCE(a.appointment_date, '-') || '|' || COALESCE(a.start_time, '-') || '|' "
            + "|| COALESCE(r.referral_number, '-') FROM appointments a LEFT JOIN time_slots t ON t.id = a.time_slot_id "
            + "LEFT JOIN healthcare_professionals h ON h.id = a.professional_id "
            + "LEFT JOIN referrals r ON r.id = a.referral_id ORDER BY a.id";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Ward.open(file);
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    @Test
    void cancellationKeepsTheAppointmentFreesTheSlotAndSurvivesRestart() {
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        TimeSlot slot = app.reg().timeSlots().find(Ward.TREMBLAY_0900);
        Console.FreedSlot result = app.console.cancelAppointment("A00001");

        Appointment a = result.appointment();
        assertSame(slot, result.freedSlot());
        assertEquals(AppointmentStatus.CANCELLED, a.getStatus());
        assertEquals("A00001", a.getAppointmentNumber());
        assertNull(a.getTimeSlot());
        assertTrue(slot.isAvailable());
        assertNull(slot.getOccupant());
        assertEquals(List.of("A00001|CANCELLED|-|HP1|2026-12-02|09:00|-"), app.rows(APPOINTMENT));
        assertEquals(List.of("cancel appointment|Appointment|admin|PT1"), app.rows("SELECT l.action || '|' || l.record_type "
                + "|| '|' || u.username || '|' || p.patient_code FROM activity_log_entries l JOIN user_accounts u "
                + "ON u.id = l.performed_by_user_id JOIN patients p ON p.id = l.patient_id WHERE l.action = 'cancel appointment'"));
        assertTrue(result.eligible().isEmpty());

        // the slot can be booked again, also after a restart; the cancelled appointment is still there
        app = Ward.restart(app, "admin");
        Appointment back = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.CANCELLED, back.getStatus());
        assertTrue(app.reg().timeSlots().find(Ward.TREMBLAY_0900).isAvailable());
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        assertEquals(List.of("A00001|CANCELLED|-|HP1|2026-12-02|09:00|-", "A00002|CONFIRMED|S0017|HP1|2026-12-02|09:00|-"),
                app.rows(APPOINTMENT));
    }

    @Test
    void referralAndResourceAllocationsAreKeptAndTheCapacityIsReleased() {
        // one room for ST1 and ST3 (clinic administrator); Dr. Tremblay and Sophie Gagnon both work at 09:00
        app.console.switchUser("cadmin");
        app.console.addResource("Exam room 1", ats.domain.ResourceType.ROOM, 1, "Main Clinic");
        app.console.defineResourceRequirement("ST1", "Exam room 1", 1);
        app.console.defineResourceRequirement("ST3", "Exam room 1", 1);
        app.console.switchUser("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        app.console.startNewBooking("PT2");
        assertEquals("no slots available", message(() -> app.console.specifyService("ST3", Ward.DEC_2, Ward.DEC_2)),
                "the only room is used at 09:00");
        app.console.cancelBooking();

        // a cardiology appointment with a referral
        app.console.switchUser("atremblay");
        Desk.issue(app, "PT3", "Cardiology", null, "Chest pain", Priority.HIGH);
        app.console.switchUser("admin");
        assertEquals("A00002", Ward.book(app, "PT3", "ST2", Ward.DEC_1, Ward.BOUCHARD_DEC1));

        app.console.cancelAppointment("A00001");
        app.console.cancelAppointment("A00002");
        assertEquals(List.of("A00001|Exam room 1"), app.rows("SELECT a.appointment_number || '|' || r.name "
                + "FROM appointment_resources ar JOIN appointments a ON a.id = ar.appointment_id "
                + "JOIN resources r ON r.id = ar.resource_id"), "the allocation is kept as a record");
        assertEquals(List.of("A00001|CANCELLED|-|HP1|2026-12-02|09:00|-", "A00002|CANCELLED|-|HP2|2026-12-01|10:00|R1"),
                app.rows(APPOINTMENT));
        assertEquals(List.of("R1|SCHEDULED"), app.rows("SELECT referral_number || '|' || status FROM referrals"),
                "the referral is neither cancelled nor erased");
        assertEquals(ReferralStatus.SCHEDULED, app.reg().referrals().find("R1").getStatus());

        // the room is free again at 09:00, now and after a restart, and the referral can be used again
        app.console.startNewBooking("PT2");
        assertEquals(List.of(Ward.GAGNON_0900), app.console.specifyService("ST3", Ward.DEC_2, Ward.DEC_2).stream()
                .map(TimeSlot::getId).toList());
        app.console.cancelBooking();
        app = Ward.restart(app, "admin");
        assertEquals("A00003", Ward.book(app, "PT2", "ST3", Ward.DEC_2, Ward.GAGNON_0900));
        assertEquals("A00004", Ward.book(app, "PT3", "ST2", Ward.DEC_1, Ward.BOUCHARD_DEC1));
    }

    @Test
    void onlyActiveAppointmentsCanBeCancelledOnceAndOnlyByStaff() {
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        assertEquals("no appointment with number A00099", message(() -> app.console.cancelAppointment("A00099")));
        app.console.switchUser("atremblay");
        assertEquals("access denied: only administrative staff can cancel appointments",
                message(() -> app.console.cancelAppointment("A00001")));
        app.console.switchUser("admin");
        app.console.cancelAppointment("A00001");
        assertEquals("appointment A00001 is CANCELLED; only a requested, confirmed or arrived appointment can be cancelled",
                message(() -> app.console.cancelAppointment("A00001")));
        assertEquals(1, Ward.logs(app, "cancel appointment"), "the second attempt changed nothing");
    }

    @Test
    void anArrivedAppointmentCanBeCancelledButNotOneWithAConsultation() {
        Path clinical = tmp.resolve("clinical.db");
        app.close();
        app = Clinic.arrivedAndWithTremblay(clinical);   // A00001 PT1 arrived with HP1, A00002 PT2 confirmed
        app.console.startConsultation("A00001");
        app.console.switchUser("admin");
        assertEquals("appointment A00001 has a consultation; it cannot be cancelled",
                message(() -> app.console.cancelAppointment("A00001")));
        app.console.switchUser("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Cough");
        app.console.endConsultation(null);
        app.console.switchUser("admin");
        assertEquals("appointment A00001 is COMPLETED; only a requested, confirmed or arrived appointment can be cancelled",
                message(() -> app.console.cancelAppointment("A00001")));

        Clinic.arrive(app, "PT2", "A00002");
        assertEquals(AppointmentStatus.CANCELLED, app.console.cancelAppointment("A00002").appointment().getStatus());
        assertEquals(List.of("A00001|COMPLETED", "A00002|CANCELLED"), TestApp.rows(clinical,
                "SELECT appointment_number || '|' || status FROM appointments ORDER BY id"));
        assertEquals(1, TestApp.count(clinical, "SELECT COUNT(*) FROM consultations"), "the consultation is untouched");
        Clinic.assertClinicalIntegrity(clinical);
        app.close();
        app = Clinic.open(file);
    }

    @Test
    void eligibleEntriesMatchTheFreedSlotAsCo29Says() {
        LocalTime t = Clinic.NINE_05;
        long byProfessional = Ward.place(app, "PT2", "HP1", null, null, null, null, Priority.ROUTINE, t);
        Ward.place(app, "PT2", "HP3", null, null, null, null, Priority.ROUTINE, t);
        long bySpecialty = Ward.place(app, "PT3", null, "Family Medicine", null, null, null, Priority.ROUTINE, t);
        Ward.place(app, "PT3", null, "Cardiology", null, null, null, Priority.ROUTINE, t);
        long byService = Ward.place(app, "PT2", null, null, "ST1", Ward.DEC_1, Ward.DEC_3, Priority.ROUTINE, t);
        Ward.place(app, "PT2", null, "Primary Care", "ST3", null, null, Priority.ROUTINE, t);
        long byDates = Ward.place(app, "PT3", null, null, null, Ward.DEC_2, Ward.DEC_2, Priority.ROUTINE, t);
        Ward.place(app, "PT3", null, null, null, Ward.DEC_3, Ward.DEC_4, Priority.ROUTINE, t);
        long removed = Ward.place(app, "PT3", "HP1", null, null, null, null, Priority.URGENT, t);
        app.console.removeFromWaitingList(removed);
        // the service rule uses the cancelled appointment's service: an ST1 request does not match a slot
        // freed by another service of the same professional (none here), and an ST3 request never matches HP1

        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        Console.FreedSlot result = app.console.cancelAppointment("A00001");
        assertEquals(List.of(byProfessional, bySpecialty, byService, byDates), Ward.ids(result.eligible()));
        assertEquals(List.of(byProfessional, bySpecialty, byService, byDates),
                Ward.ids(app.console.getEligibleEntries(Ward.TREMBLAY_0900)), "the same list for an offer");
    }

    @Test
    void eligibleEntriesAreRankedUrgentHighRoutineThenOldestThenId() {
        long routineOld = Ward.place(app, "PT2", "HP1", null, null, null, null, Priority.ROUTINE, LocalTime.of(8, 0));
        long highLate = Ward.place(app, "PT3", "HP1", null, null, null, null, Priority.HIGH, LocalTime.of(8, 10));
        long urgent = Ward.place(app, "PT2", null, "Family Medicine", null, null, null, Priority.URGENT, LocalTime.of(8, 20));
        long highEarly = Ward.place(app, "PT3", null, null, null, Ward.DEC_2, Ward.DEC_2, Priority.HIGH, LocalTime.of(8, 5));
        long routineSameTime = Ward.place(app, "PT1", "HP1", null, null, null, null, Priority.ROUTINE, LocalTime.of(8, 0));
        List<Long> expected = List.of(urgent, highEarly, highLate, routineOld, routineSameTime);

        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        assertEquals(expected, Ward.ids(app.console.cancelAppointment("A00001").eligible()));

        // the same order after a restart (rebuilt from the stored timestamps and ids)
        app = Ward.restart(app, "admin");
        assertEquals(expected, Ward.ids(app.console.getEligibleEntries(Ward.TREMBLAY_0900)));
    }

    @Test
    void anotherProgramCancelledFirst() {
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        try (TestApp other = Clinic.open(file)) {
            other.console.cancelAppointment("A00001");
        }
        assertEquals("appointment A00001 was changed in another session; nothing was changed here and the data was "
                + "reloaded", message(() -> app.console.cancelAppointment("A00001")));
        assertEquals(AppointmentStatus.CANCELLED, app.reg().appointments().find("A00001").getStatus(), "reloaded");
        assertTrue(app.reg().timeSlots().find(Ward.TREMBLAY_0900).isAvailable());
        assertEquals(1, Ward.logs(app, "cancel appointment"));
    }

    @Test
    void entriesAddedByAnotherProgramAreReturned() {
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        long theirs;
        try (TestApp other = Clinic.open(file)) {
            theirs = Ward.place(other, "PT2", "HP1", null, null, null, null, Priority.HIGH, Clinic.NINE_05);
        }
        Console.FreedSlot result = app.console.cancelAppointment("A00001");
        assertEquals(List.of(theirs), Ward.ids(result.eligible()));
        assertSame(app.reg().waitingList().find(theirs), result.eligible().get(0), "registries were reloaded");
        assertSame(app.reg().timeSlots().find(Ward.TREMBLAY_0900), result.freedSlot());
    }

    @Test
    void aFailedCancellationLeavesTheAppointmentAndItsSlotAsTheyWere() {
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        assertThrows(PersistenceException.class, () -> app.console.cancelAppointment("A00001"));
        Clinic.dropTrigger(file);
        assertEquals(List.of("A00001|CONFIRMED|S0017|HP1|2026-12-02|09:00|-"), app.rows(APPOINTMENT));
        Appointment a = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
        TimeSlot slot = app.reg().timeSlots().find(Ward.TREMBLAY_0900);
        assertSame(slot, a.getTimeSlot());
        assertFalse(slot.isAvailable());
        assertSame(a, slot.getOccupant());
        assertEquals(0, Ward.logs(app, "cancel appointment"));
        assertEquals(AppointmentStatus.CANCELLED, app.console.cancelAppointment("A00001").appointment().getStatus());
    }
}
