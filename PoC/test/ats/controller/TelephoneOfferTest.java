package ats.controller;

import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.AvailabilityCriteria;
import ats.domain.Priority;
import ats.domain.TimeSlot;
import ats.domain.WaitingListEntry;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO30-CO34 and the acceptance through UC1 (CO5): an offer holds the freed slot for one patient (also
// for another program and after a restart), the offered patient is booked through UC1 and the entry
// becomes Scheduled; declined, unanswered and removed entries release the slot; the priority changes the
// ranking; stale or failed changes leave no phantom offer.
// Set-up: A00001 (PT1, ST1, Dr. Tremblay, S0017 2026-12-02 09:00) is cancelled. Waiting for Dr. Tremblay:
// PT2 HIGH (requested 08:00) and PT3 ROUTINE (08:30); so PT2 ranks first.
class TelephoneOfferTest {

    private static final String SLOT = Ward.TREMBLAY_0900;

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;
    private long cote;
    private long girard;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Ward.open(file);
        cote = Ward.place(app, "PT2", "HP1", null, null, null, null, Priority.HIGH, LocalTime.of(8, 0));
        girard = Ward.place(app, "PT3", "HP1", null, null, null, null, Priority.ROUTINE, LocalTime.of(8, 30));
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, SLOT));
        assertEquals(List.of(cote, girard), Ward.ids(app.console.cancelAppointment("A00001").eligible()));
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    private TimeSlot slot() {
        return app.reg().timeSlots().find(SLOT);
    }

    // CO2-CO4 for ST1 on 2026-12-02; the refusal, or the details
    private String select(String patientId) {
        app.console.startNewBooking(patientId);
        try {
            app.console.specifyService("ST1", Ward.DEC_2, Ward.DEC_2);
            return app.console.selectTimeSlot(SLOT);
        } catch (RuntimeException e) {
            app.console.cancelBooking();
            return "refused: " + e.getMessage();
        }
    }

    @Test
    void theOfferHoldsTheSlotForThatPatientOnly() {
        assertTrue(message(() -> app.console.offerAppointment(girard, SLOT)).startsWith("waiting list entry " + girard
                + " is not next for slot S0017: entry " + cote));
        assertTrue(app.console.offerAppointment(cote, SLOT).startsWith("Slot S0017 (2026-12-02 09:00) is offered to Olivier Cote"));
        assertEquals("OFFERED|S0017|-", Ward.status(app, cote));
        assertSame(app.reg().waitingList().find(cote), slot().getOffer());
        assertTrue(slot().isAvailable(), "an offered slot is not occupied");
        assertEquals(0, Ward.logs(app, "offer appointment"), "CO30 has no log entry");

        // hidden from searches and other patients' bookings, refused to a second offer
        assertFalse(app.console.searchAvailability(new AvailabilityCriteria(app.reg().serviceTypes().find("ST1"), null, null),
                Ward.DEC_2, Ward.DEC_2).contains(slot()));
        assertTrue(select("PT3").startsWith("refused: "));
        assertTrue(message(() -> app.console.offerAppointment(girard, SLOT)).startsWith("slot S0017 is already offered to "
                + "waiting list entry " + cote));
        assertEquals("waiting list entry " + cote + " is OFFERED, not WAITING, so it cannot be given a new priority",
                message(() -> app.console.updateWaitingListPriority(cote, Priority.URGENT)));
    }

    @Test
    void theOfferedPatientIsBookedThroughUc1AndTheEntryBecomesScheduled() {
        app.console.offerAppointment(cote, SLOT);
        assertTrue(select("PT2").contains("Patient: Olivier Cote"));
        assertEquals("A00002", app.console.confirmAppointment());
        assertEquals("SCHEDULED|-|A00002", Ward.status(app, cote));
        WaitingListEntry w = app.reg().waitingList().find(cote);
        assertEquals(WaitingListEntry.Status.SCHEDULED, w.getStatus());
        assertSame(app.reg().appointments().find("A00002"), w.getAppointment());
        assertNull(slot().getOffer());
        assertEquals(List.of("add to waiting list", "book appointment"), app.rows("SELECT action FROM activity_log_entries l "
                + "JOIN patients p ON p.id = l.patient_id WHERE p.patient_code = 'PT2' ORDER BY l.id"));

        app = Ward.restart(app, "admin");
        WaitingListEntry back = app.reg().waitingList().find(cote);
        assertEquals(WaitingListEntry.Status.SCHEDULED, back.getStatus());
        assertSame(app.reg().appointments().find("A00002"), back.getAppointment());
        assertFalse(slot().isAvailable());
        assertEquals("waiting list entry " + cote + " is SCHEDULED and cannot be removed",
                message(() -> app.console.removeFromWaitingList(cote)));
    }

    @Test
    void anAbandonedBookingLeavesTheOfferInPlace() {
        app.console.offerAppointment(cote, SLOT);
        select("PT2");
        app.console.cancelBooking();
        assertEquals("OFFERED|S0017|-", Ward.status(app, cote));
        assertSame(app.reg().waitingList().find(cote), slot().getOffer());
    }

    @Test
    void aDeclinedOfferIsKeptAndTheNextPatientCanBeOffered() {
        app.console.offerAppointment(cote, SLOT);
        app.console.declineOffer(cote);
        assertEquals("OFFER_DECLINED|-|-", Ward.status(app, cote));
        assertNull(slot().getOffer());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE record_type = 'WaitingListEntry' "
                + "AND action <> 'add to waiting list'"), "CO31 has no log entry");
        assertEquals(List.of(girard), Ward.ids(app.console.getEligibleEntries(SLOT)));
        app.console.offerAppointment(girard, SLOT);
        assertEquals("OFFERED|S0017|-", Ward.status(app, girard));
        assertEquals("waiting list entry " + cote + " is OFFER_DECLINED, not OFFERED, so it cannot be declined",
                message(() -> app.console.declineOffer(cote)));

        // CO33 after a decline, as the use case allows; the declined history stays on the row until then
        app.console.removeFromWaitingList(cote);
        assertEquals("REMOVED|-|-", Ward.status(app, cote));
    }

    @Test
    void anUnansweredOfferReturnsToWaitingAndIsNotOfferedTheSameSlotAgain() {
        app.console.offerAppointment(cote, SLOT);
        app.console.recordOfferNotAnswered(cote);
        assertEquals("WAITING|-|-", Ward.status(app, cote));
        assertEquals(1, Ward.logs(app, "offer not answered"));
        assertNull(slot().getOffer());
        assertEquals(java.util.Set.of(cote), app.console.getUnansweredEntries(SLOT));
        assertEquals(List.of(cote, girard), Ward.ids(app.console.getEligibleEntries(SLOT)), "still eligible, still first");
        assertTrue(message(() -> app.console.offerAppointment(cote, SLOT)).startsWith("waiting list entry " + cote
                + " did not answer an offer of slot S0017 in this session"));
        app.console.offerAppointment(girard, SLOT);
        assertEquals("OFFERED|S0017|-", Ward.status(app, girard));
        assertEquals("A00002", Ward.book(app, "PT3", "ST1", Ward.DEC_2, SLOT));
        assertEquals("SCHEDULED|-|A00002", Ward.status(app, girard));

        // the session memory is reset by switching user: the unanswered patient can be called again later
        app.console.switchUser("admin");
        assertTrue(app.console.getUnansweredEntries(SLOT).isEmpty());
    }

    @Test
    void removalReleasesAnOfferAndARemovedEntryCannotBeOffered() {
        app.console.offerAppointment(cote, SLOT);
        assertTrue(app.console.removeFromWaitingList(cote).endsWith("slot S0017 is no longer offered to this patient."));
        assertEquals("REMOVED|-|-", Ward.status(app, cote));
        assertEquals(1, Ward.logs(app, "remove from waiting list"));
        assertNull(slot().getOffer());
        assertEquals("waiting list entry " + cote + " is REMOVED, not WAITING, so it cannot be offered a slot",
                message(() -> app.console.offerAppointment(cote, SLOT)));
        assertEquals("waiting list entry " + cote + " is REMOVED and cannot be removed",
                message(() -> app.console.removeFromWaitingList(cote)));
        assertEquals(List.of(girard), Ward.ids(app.console.getEligibleEntries(SLOT)));
        app = Ward.restart(app, "admin");
        assertEquals(WaitingListEntry.Status.REMOVED, app.reg().waitingList().find(cote).getStatus());
        assertEquals(2, app.reg().waitingList().getAll().size(), "the removed entry is loaded, not deleted");
    }

    @Test
    void aNewPriorityChangesTheRankingAndIsLogged() {
        assertEquals("access denied: only administrative staff can change waiting list priorities", Ward.message(() -> {
            app.console.switchUser("atremblay");
            app.console.updateWaitingListPriority(girard, Priority.URGENT);
        }));
        app.console.switchUser("admin");
        app.console.updateWaitingListPriority(girard, Priority.URGENT);
        assertEquals(1, Ward.logs(app, "update waiting list priority"));
        assertEquals(List.of(girard, cote), Ward.ids(app.console.getEligibleEntries(SLOT)));
        assertTrue(message(() -> app.console.offerAppointment(cote, SLOT)).contains("is not next"));
        app = Ward.restart(app, "admin");
        assertEquals(Priority.URGENT, app.reg().waitingList().find(girard).getPriority());
        assertEquals(List.of(girard, cote), Ward.ids(app.console.getEligibleEntries(SLOT)));
    }

    @Test
    void anOfferSurvivesARestart() {
        app.console.offerAppointment(cote, SLOT);
        app = Ward.restart(app, "admin");
        WaitingListEntry w = app.reg().waitingList().find(cote);
        assertEquals(WaitingListEntry.Status.OFFERED, w.getStatus());
        assertSame(w, slot().getOffer());
        assertSame(slot(), w.getOfferedSlot());
        assertTrue(slot().isAvailable());
        assertTrue(select("PT3").startsWith("refused: "));
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", Ward.DEC_2, SLOT));
        assertEquals("SCHEDULED|-|A00002", Ward.status(app, cote));
    }

    // CO30: a program offers only a slot it freed in its own session, so the other program frees S0017 itself
    // (books it, then cancels the booking) before it offers it
    private static void freeInOwnSession(TestApp other) {
        other.console.cancelAppointment(Ward.book(other, "PT1", "ST1", Ward.DEC_2, SLOT));
    }

    @Test
    void twoProgramsCannotOfferOneSlotToTwoPatients() {
        try (TestApp other = Clinic.open(file)) {
            freeInOwnSession(other);
            other.console.offerAppointment(cote, SLOT);   // the other program offers first
        }
        // this program still believes the slot is free: its offer to the next patient is refused...
        assertTrue(message(() -> app.console.offerAppointment(cote, SLOT)).startsWith("slot S0017 was already offered"));
        assertSame(app.reg().waitingList().find(cote), slot().getOffer(), "...and it reloaded the offer");
        assertEquals(1, app.count("SELECT COUNT(*) FROM waiting_list_entries WHERE status = 'OFFERED'"));
    }

    @Test
    void aBookingWithStaleMemoryCannotTakeOrMisuseAnOffer() {
        try (TestApp other = Clinic.open(file)) {
            freeInOwnSession(other);
            other.console.offerAppointment(cote, SLOT);
        }
        // another patient: refused, the slot is offered in the database
        assertTrue(select("PT3").contains("Date and time: 2026-12-02 09:00"));
        assertEquals("slot no longer available", message(() -> app.console.confirmAppointment()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments WHERE status = 'CONFIRMED'"));

        // the offered patient is refused once with a reload, then booked, and the entry is Scheduled
        try (TestApp other = Clinic.open(file)) {
            other.console.declineOffer(cote);
            freeInOwnSession(other);
            other.console.offerAppointment(girard, SLOT);
        }
        app = Ward.restart(app, "admin");
        try (TestApp other = Clinic.open(file)) {
            other.console.recordOfferNotAnswered(girard);   // the offer this program knows is closed elsewhere
        }
        select("PT3");
        assertEquals("the waiting list offer of slot S0017 was closed in another session; the data was reloaded, select "
                + "the slot again", message(() -> app.console.confirmAppointment()));
        assertEquals("WAITING|-|-", Ward.status(app, girard), "a withdrawn offer is not accepted");
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments WHERE status = 'CONFIRMED'"));
        assertEquals("A00004", Ward.book(app, "PT3", "ST1", Ward.DEC_2, SLOT), "an ordinary booking now");
        assertEquals("WAITING|-|-", Ward.status(app, girard), "booking without an offer does not schedule the entry");
    }

    @Test
    void aFailedTransitionLeavesNoPhantomOfferOrStaleMemory() {
        Clinic.failOn(file, "BEFORE UPDATE ON waiting_list_entries");
        assertThrows(PersistenceException.class, () -> app.console.offerAppointment(cote, SLOT));
        assertEquals("WAITING|-|-", Ward.status(app, cote));
        assertNull(slot().getOffer());
        assertEquals(WaitingListEntry.Status.WAITING, app.reg().waitingList().find(cote).getStatus());
        Clinic.dropTrigger(file);

        app.console.offerAppointment(cote, SLOT);
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        assertThrows(PersistenceException.class, () -> app.console.recordOfferNotAnswered(cote));
        assertThrows(PersistenceException.class, () -> app.console.removeFromWaitingList(cote));
        assertEquals("OFFERED|S0017|-", Ward.status(app, cote));
        assertSame(app.reg().waitingList().find(cote), slot().getOffer());
        assertTrue(app.console.getUnansweredEntries(SLOT).isEmpty(), "a failed CO32 is not remembered");

        // the acceptance: a failure after the appointment insert leaves neither the appointment nor Scheduled
        select("PT2");
        assertThrows(PersistenceException.class, () -> app.console.confirmAppointment());
        Clinic.dropTrigger(file);
        assertEquals("OFFERED|S0017|-", Ward.status(app, cote));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments WHERE status = 'CONFIRMED'"));
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", Ward.DEC_2, SLOT));
        assertEquals("SCHEDULED|-|A00002", Ward.status(app, cote));
    }
}
