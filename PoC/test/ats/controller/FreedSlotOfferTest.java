package ats.controller;

import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Priority;
import ats.domain.TimeSlot;
import ats.domain.WaitingListEntry;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO30 precondition (review correction): a telephone offer is made only for a slot freed by
// cancelAppointment() (CO29) or, as the documented Task 6 extension, by confirmReschedule(), in this
// program session. An ordinary free slot is refused and nothing changes. An Offered entry needs no such
// session: after a restart it can still be accepted (UC1), declined (CO31) or recorded as unanswered (CO32).
// Set-up: waiting for Dr. Tremblay (HP1): PT2 Olivier Cote HIGH (08:00), PT3 Thomas Girard ROUTINE (08:30).
// S0017 (09:00) and S0018 (09:30) are Dr. Tremblay's ST1 slots on 2026-12-02.
class FreedSlotOfferTest {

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

    // every stored row the offer could change
    private List<String> snapshot() {
        List<String> rows = new java.util.ArrayList<>(app.rows("SELECT id || '|' || status || '|' || priority || '|' "
                + "|| COALESCE(offered_slot_id, '-') || '|' || COALESCE(resulting_appointment_id, '-') "
                + "FROM waiting_list_entries ORDER BY id"));
        rows.addAll(app.rows("SELECT slot_code || '|' || professional_id || '|' || slot_date || ' ' || start_time FROM time_slots ORDER BY id"));
        rows.add("log " + app.count("SELECT COUNT(*) FROM activity_log_entries"));
        rows.add("appointments " + app.count("SELECT COUNT(*) FROM appointments"));
        return rows;
    }

    @Test
    void anOrdinaryFreeSlotCannotBeOfferedAndNothingChanges() {
        assertEquals(List.of(cote, girard), Ward.ids(app.console.getEligibleEntries(Ward.TREMBLAY_0930)),
                "the patients match the slot...");
        List<String> before = snapshot();
        assertEquals("slot S0018 was not freed by a cancellation or a reschedule in this session; only such a slot can "
                + "be offered to a waiting list patient (CO30)", message(() -> app.console.offerAppointment(cote,
                Ward.TREMBLAY_0930)), "...but it was never freed");
        assertEquals(before, snapshot());
        assertNull(slot(Ward.TREMBLAY_0930).getOffer());
        assertEquals(WaitingListEntry.Status.WAITING, app.reg().waitingList().find(cote).getStatus());
        assertFalse(app.console.isFreedInThisSession(Ward.TREMBLAY_0930));
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930), "still bookable normally");
    }

    @Test
    void aSlotFreedByACancellationIsOfferedToTheHighestRankedPatient() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        assertFalse(app.console.isFreedInThisSession(Ward.TREMBLAY_0900), "booked, not freed");
        app.console.cancelAppointment("A00001");
        assertTrue(app.console.isFreedInThisSession(Ward.TREMBLAY_0900));
        assertEquals(List.of(Ward.TREMBLAY_0900), app.console.getFreedSlots().stream().map(TimeSlot::getId).toList());
        assertTrue(message(() -> app.console.offerAppointment(girard, Ward.TREMBLAY_0900))
                .startsWith("waiting list entry " + girard + " is not next for slot S0017: entry " + cote));
        assertTrue(app.console.offerAppointment(cote, Ward.TREMBLAY_0900).startsWith("Slot S0017 (2026-12-02 09:00) is "
                + "offered to Olivier Cote"));
        assertEquals("OFFERED|S0017|-", Ward.status(app, cote));
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        assertEquals("SCHEDULED|-|A00002", Ward.status(app, cote));
        assertFalse(app.console.isFreedInThisSession(Ward.TREMBLAY_0900), "booked again: no longer offerable");
        assertTrue(app.console.getFreedSlots().isEmpty());
    }

    @Test
    void aSlotFreedByARescheduleCanBeOffered() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930);
        app.console.startReschedule("A00001");
        app.console.searchRescheduleSlots(Ward.DEC_2, Ward.DEC_2);
        app.console.selectRescheduleSlot(Ward.MARTIN_0900);
        Console.FreedSlot freed = app.console.confirmReschedule();
        assertSame(slot(Ward.TREMBLAY_0930), freed.freedSlot());
        assertEquals(List.of(cote, girard), Ward.ids(freed.eligible()));
        assertTrue(app.console.isFreedInThisSession(Ward.TREMBLAY_0930));
        app.console.offerAppointment(cote, Ward.TREMBLAY_0930);
        assertEquals("OFFERED|S0018|-", Ward.status(app, cote));
        // the slot the appointment moved to was not freed
        assertFalse(app.console.isFreedInThisSession(Ward.MARTIN_0900));
    }

    @Test
    void offersMadeBeforeARestartCanStillBeAcceptedOrRecordedAsUnanswered() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930);
        app.console.cancelAppointment("A00001");
        app.console.offerAppointment(cote, Ward.TREMBLAY_0900);
        app.console.cancelAppointment("A00002");
        app.console.offerAppointment(girard, Ward.TREMBLAY_0930);

        app = Ward.restart(app, "admin");   // the cancelling session is over
        assertTrue(app.console.getFreedSlots().isEmpty());
        assertEquals("A00003", Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900), "accepted through UC1");
        assertEquals("SCHEDULED|-|A00003", Ward.status(app, cote));
        assertTrue(app.console.recordOfferNotAnswered(girard).startsWith("Entry " + girard + " (Thomas Girard) did not "
                + "answer"));
        assertEquals("WAITING|-|-", Ward.status(app, girard));
        assertEquals(1, Ward.logs(app, "offer not answered"));

        // a new offer of S0018 needs a slot freed in this session: this one is only free. Girard did not
        // answer it (skipped in this session), so the next patient would be PT1, but the slot is not offerable
        assertTrue(message(() -> app.console.offerAppointment(girard, Ward.TREMBLAY_0930))
                .startsWith("waiting list entry " + girard + " did not answer an offer of slot S0018 in this session"));
        long lavoie = Ward.place(app, "PT1", "HP1", null, null, null, null, Priority.ROUTINE, LocalTime.of(9, 0));
        assertEquals("slot S0018 was not freed by a cancellation or a reschedule in this session; only such a slot can "
                + "be offered to a waiting list patient (CO30)", message(() -> app.console.offerAppointment(lavoie,
                Ward.TREMBLAY_0930)));
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries WHERE status = 'OFFERED'"));
    }

    @Test
    void anOfferMadeBeforeARestartCanStillBeDeclined() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        app.console.cancelAppointment("A00001");
        app.console.offerAppointment(cote, Ward.TREMBLAY_0900);
        app = Ward.restart(app, "admin");
        assertSame(app.reg().waitingList().find(cote), slot(Ward.TREMBLAY_0900).getOffer());
        app.console.declineOffer(cote);
        assertEquals("OFFER_DECLINED|-|-", Ward.status(app, cote));
        assertNull(slot(Ward.TREMBLAY_0900).getOffer());
    }

    @Test
    void aFreedSlotThatIsOccupiedAgainIsRefused() {
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        app.console.cancelAppointment("A00001");

        // booked meanwhile by another program: this program's memory is stale; the database recheck refuses
        try (TestApp other = Clinic.open(file)) {
            assertEquals("A00002", Ward.book(other, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        }
        assertTrue(slot(Ward.TREMBLAY_0900).isAvailable(), "stale memory");
        assertEquals("slot S0017 is no longer free", message(() -> app.console.offerAppointment(cote, Ward.TREMBLAY_0900)));
        assertEquals("WAITING|-|-", Ward.status(app, cote));
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries WHERE status = 'OFFERED'"));
        assertFalse(slot(Ward.TREMBLAY_0900).isAvailable(), "the data was reloaded");

        // freed again here, then booked again here: the slot is not free (and no longer offerable)
        app.console.cancelAppointment("A00002");
        assertEquals("A00003", Ward.book(app, "PT3", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        assertEquals("slot S0017 is not free", message(() -> app.console.offerAppointment(cote, Ward.TREMBLAY_0900)));
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries WHERE status = 'OFFERED'"));
    }
}
