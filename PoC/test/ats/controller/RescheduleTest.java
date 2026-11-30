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
import ats.domain.Priority;
import ats.domain.ReferralStatus;
import ats.domain.ResourceType;
import ats.domain.TimeSlot;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Reschedule Appointment (staff): a Confirmed appointment moves to another bookable slot (CO21: a
// professional who provides the service and whom the referral covers, in the date range, free, not
// offered, with enough resources, its own use not counted). The same row keeps its number, the old slot
// is freed and reported with the eligible waiting list entries, the allocations follow, the move is
// logged, all in one transaction. The referral's status is not changed.
class RescheduleTest {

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

    private TimeSlot slot(String id) {
        return app.reg().timeSlots().find(id);
    }

    private List<String> search(String number, java.time.LocalDate from, java.time.LocalDate to) {
        app.console.startReschedule(number);
        return app.console.searchRescheduleSlots(from, to).stream().map(TimeSlot::getId).toList();
    }

    private String stored(String number) {
        return app.rows("SELECT a.id || '|' || a.status || '|' || h.professional_code || '|' || t.slot_code || '|' "
                + "|| a.appointment_date || ' ' || a.start_time || '-' || a.end_time FROM appointments a "
                + "JOIN healthcare_professionals h ON h.id = a.professional_id JOIN time_slots t ON t.id = a.time_slot_id "
                + "WHERE a.appointment_number = '" + number + "'").get(0);
    }

    @Test
    void theAppointmentMovesToAnotherProfessionalKeepingItsRowAndNumber() {
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        long waiting = Ward.place(app, "PT2", "HP1", null, null, null, null, Priority.HIGH, LocalTime.of(8, 0));
        assertEquals("1|CONFIRMED|HP1|S0017|2026-12-02 09:00-09:30", stored("A00001"));

        assertEquals(List.of("S0015", "S0018"), search("A00001", Ward.DEC_2, Ward.DEC_2),
                "Dr. Martin (Family Medicine) provides ST1; not the current slot, not Gagnon's ST3 slot");
        assertTrue(app.console.selectRescheduleSlot(Ward.MARTIN_0900).startsWith("Move appointment A00001"));
        Console.FreedSlot freed = app.console.confirmReschedule();

        assertSame(slot(Ward.TREMBLAY_0900), freed.freedSlot());
        assertEquals(List.of(waiting), Ward.ids(freed.eligible()), "the old slot is reported with its eligible entries");
        assertEquals("1|CONFIRMED|HP6|S0015|2026-12-02 09:00-09:30", stored("A00001"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments"), "the same row, no new appointment");
        assertEquals(1, Ward.logs(app, "reschedule appointment"));
        assertTrue(slot(Ward.TREMBLAY_0900).isAvailable());
        assertSame(app.reg().appointments().find("A00001"), slot(Ward.MARTIN_0900).getOccupant());
        assertNull(app.console.getCurrentReschedule());

        app = Ward.restart(app, "admin");
        Appointment a = app.reg().appointments().find("A00001");
        assertSame(slot(Ward.MARTIN_0900), a.getTimeSlot());
        assertEquals("HP6", a.getProfessional().getId());
        assertTrue(slot(Ward.TREMBLAY_0900).isAvailable());
        assertFalse(slot(Ward.MARTIN_0900).isAvailable());
        assertEquals("A00002", Ward.book(app, "PT3", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900), "the freed slot is bookable");
    }

    @Test
    void onlySuitableFreeSlotsInTheRangeAreProposed() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930);
        assertEquals(List.of("S0015"), search("A00001", Ward.DEC_2, Ward.DEC_2), "S0018 is occupied");
        assertEquals("slot S0019 is not in the proposed list; search the slots for the new dates first",
                message(() -> app.console.selectRescheduleSlot(Ward.GAGNON_0900)));
        assertEquals("slot S0018 is not in the proposed list; search the slots for the new dates first",
                message(() -> app.console.selectRescheduleSlot(Ward.TREMBLAY_0930)));
        assertTrue(message(() -> app.console.searchRescheduleSlots(Ward.DEC_3, Ward.DEC_4)).startsWith("no slots available"),
                "outside the range of the free ST1 slots");
        assertEquals("the from date is after the to date",
                message(() -> app.console.searchRescheduleSlots(Ward.DEC_3, Ward.DEC_2)));

        // a slot offered to a waiting list patient is not proposed either
        Ward.place(app, "PT3", "HP1", null, null, null, null, Priority.ROUTINE, LocalTime.of(8, 0));
        long entry = Ward.ids(app.console.cancelAppointment("A00002").eligible()).get(0);
        app.console.offerAppointment(entry, Ward.TREMBLAY_0930);
        assertEquals(List.of("S0015"), search("A00001", Ward.DEC_2, Ward.DEC_2));
        app.console.cancelReschedule();
        assertEquals(0, Ward.logs(app, "reschedule appointment"));
    }

    @Test
    void onlyStaffRescheduleAndOnlyAConfirmedAppointment() {
        assertEquals("A00001", app.book("PT1", "ST1", Clinic.NOV_30, Clinic.NOV_30, "S0009"));
        Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        Ward.book(app, "PT3", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930);
        app.console.switchUser("atremblay");
        assertEquals("access denied: only administrative staff can reschedule appointments",
                message(() -> app.console.startReschedule("A00002")));
        app.console.switchUser("admin");

        Clinic.arrive(app, "PT1", "A00001");
        assertEquals("appointment A00001 is ARRIVED; only a confirmed appointment can be rescheduled",
                message(() -> app.console.startReschedule("A00001")));
        app.console.cancelAppointment("A00003");
        assertEquals("appointment A00003 is CANCELLED; only a confirmed appointment can be rescheduled",
                message(() -> app.console.startReschedule("A00003")));
        assertEquals("no appointment with number A00099", message(() -> app.console.startReschedule("A00099")));

        // cancelled while it was being rescheduled (in this program): the reschedule is abandoned
        app.console.startReschedule("A00002");
        app.console.searchRescheduleSlots(Ward.DEC_2, Ward.DEC_2);
        app.console.selectRescheduleSlot(Ward.MARTIN_0900);
        app.console.cancelAppointment("A00002");
        assertNull(app.console.getCurrentReschedule());
        assertEquals("select the appointment to reschedule first", message(() -> app.console.confirmReschedule()));
        assertEquals(0, Ward.logs(app, "reschedule appointment"));
        assertTrue(slot(Ward.MARTIN_0900).isAvailable());
    }

    @Test
    void theReferralMustCoverTheNewProfessionalAndKeepsItsStatus() {
        app.console.switchUser("atremblay");
        Desk.issue(app, "PT1", null, "HP2", "Chest pain on exertion", Priority.HIGH);              // R1: Dr. Bouchard
        Desk.issue(app, "PT2", "Cardiology", null, "Palpitations at rest", Priority.ROUTINE);    // R2: Cardiology
        app.console.switchUser("admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST2", Ward.DEC_1, Ward.BOUCHARD_DEC1));
        assertEquals(ReferralStatus.SCHEDULED, app.reg().referrals().find("R1").getStatus());

        // R1 names Dr. Bouchard: Dr. Lefebvre's Cardiology slot is not proposed
        app.console.startReschedule("A00001");
        assertTrue(message(() -> app.console.searchRescheduleSlots(Ward.DEC_1, Ward.DEC_4)).startsWith("no slots available"));
        app.console.cancelReschedule();

        // R2 names the specialty: PT2 can move from Dr. Bouchard to Dr. Lefebvre
        app.console.cancelAppointment("A00001");
        assertEquals("A00002", Ward.book(app, "PT2", "ST2", Ward.DEC_1, Ward.BOUCHARD_DEC1));
        assertEquals(List.of("S0016"), search("A00002", Ward.DEC_1, Ward.DEC_4));
        app.console.selectRescheduleSlot(Ward.LEFEBVRE_DEC3);
        app.console.confirmReschedule();
        assertEquals("2|CONFIRMED|HP7|S0016|2026-12-03 10:00-11:00", stored("A00002"));
        assertEquals(List.of("R1|SCHEDULED", "R2|SCHEDULED"),
                app.rows("SELECT referral_number || '|' || status FROM referrals ORDER BY id"), "statuses unchanged");
        assertEquals("R2", app.rows("SELECT r.referral_number FROM appointments a JOIN referrals r ON r.id = a.referral_id "
                + "WHERE a.appointment_number = 'A00002'").get(0));

        // a referral cancelled in another program meanwhile: the move is refused
        Clinic.exec(file, "UPDATE referrals SET status = 'CANCELLED' WHERE referral_number = 'R2'");
        assertEquals(List.of("S0011"), search("A00002", Ward.DEC_1, Ward.DEC_4));
        app.console.selectRescheduleSlot(Ward.BOUCHARD_DEC1);
        assertEquals("referral R2 is no longer valid; the appointment was not moved",
                message(() -> app.console.confirmReschedule()));
        assertEquals("2|CONFIRMED|HP7|S0016|2026-12-03 10:00-11:00", stored("A00002"));
    }

    @Test
    void resourcesAreCheckedWithoutTheAppointmentsOwnUseAndFollowTheMove() {
        app = Ward.restart(app, "cadmin");
        app.console.addResource("Exam room 1", ResourceType.ROOM, 1, "Main Clinic");
        app.console.defineResourceRequirement("ST1", "Exam room 1", 1);
        app = Ward.restart(app, "admin");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.MARTIN_0900));    // 09:00-09:30
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930));  // 09:30-10:00

        // A00002 cannot move to 09:00: the only room is used by A00001 then
        assertTrue(message(() -> search("A00002", Ward.DEC_2, Ward.DEC_2)).startsWith("no slots available"));
        app.console.cancelReschedule();

        // A00001 can move to Dr. Tremblay at 09:00: its own use of the room does not count
        assertEquals(List.of("S0017"), search("A00001", Ward.DEC_2, Ward.DEC_2));
        app.console.selectRescheduleSlot(Ward.TREMBLAY_0900);
        app.console.confirmReschedule();
        assertEquals("1|CONFIRMED|HP1|S0017|2026-12-02 09:00-09:30", stored("A00001"));
        assertEquals(List.of("A00001|Exam room 1", "A00002|Exam room 1"), app.rows("SELECT a.appointment_number || '|' "
                + "|| r.name FROM appointment_resources ar JOIN appointments a ON a.id = ar.appointment_id "
                + "JOIN resources r ON r.id = ar.resource_id ORDER BY a.id"));
        app = Ward.restart(app, "admin");
        assertEquals(List.of("Exam room 1"), app.reg().appointments().find("A00001").getResources().stream()
                .map(r -> r.getName()).toList());
        assertTrue(message(() -> app.book("PT3", "ST1", Ward.DEC_2, Ward.DEC_2, Ward.MARTIN_0900))
                .startsWith("no slots available"), "the room is still used at 09:00 by A00001, now with Dr. Tremblay");
        app.console.cancelBooking();
    }

    @Test
    void aSlotTakenByAnotherProgramIsNotUsedAndNothingMoves() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        app.console.startReschedule("A00001");
        app.console.searchRescheduleSlots(Ward.DEC_2, Ward.DEC_2);
        app.console.selectRescheduleSlot(Ward.MARTIN_0900);
        try (TestApp other = Clinic.open(file)) {
            assertEquals("A00002", Ward.book(other, "PT2", "ST1", Ward.DEC_2, Ward.MARTIN_0900));
        }
        assertEquals("slot S0015 is no longer available; the appointment was not moved",
                message(() -> app.console.confirmReschedule()));
        assertEquals("1|CONFIRMED|HP1|S0017|2026-12-02 09:00-09:30", stored("A00001"));
        assertSame(slot(Ward.TREMBLAY_0900), app.reg().appointments().find("A00001").getTimeSlot());
        assertEquals(0, Ward.logs(app, "reschedule appointment"));

        // cancelled by another program: the conditional update finds nothing to move
        app = Ward.restart(app, "admin");
        app.console.startReschedule("A00001");
        app.console.searchRescheduleSlots(Ward.DEC_2, Ward.DEC_2);
        app.console.selectRescheduleSlot(Ward.TREMBLAY_0930);
        try (TestApp other = Clinic.open(file)) {
            other.console.cancelAppointment("A00001");
        }
        assertEquals("appointment A00001 was changed in another session; nothing was changed here and the data was reloaded",
                message(() -> app.console.confirmReschedule()));
        assertEquals("CANCELLED", app.rows("SELECT status FROM appointments WHERE appointment_number = 'A00001'").get(0));
        assertTrue(slot(Ward.TREMBLAY_0930).isAvailable());
        assertEquals(0, Ward.logs(app, "reschedule appointment"));
    }

    @Test
    void aFailureLeavesTheAppointmentWhereItWas() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        app.console.startReschedule("A00001");
        app.console.searchRescheduleSlots(Ward.DEC_2, Ward.DEC_2);
        app.console.selectRescheduleSlot(Ward.MARTIN_0900);
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        assertThrows(PersistenceException.class, () -> app.console.confirmReschedule());
        Clinic.dropTrigger(file);
        assertEquals("1|CONFIRMED|HP1|S0017|2026-12-02 09:00-09:30", stored("A00001"));
        Appointment a = app.reg().appointments().find("A00001");
        assertSame(slot(Ward.TREMBLAY_0900), a.getTimeSlot(), "memory was reloaded");
        assertTrue(slot(Ward.MARTIN_0900).isAvailable());
        assertFalse(slot(Ward.TREMBLAY_0900).isAvailable());
        assertEquals(0, Ward.logs(app, "reschedule appointment"));
    }
}
