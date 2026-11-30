package ats.controller;

import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Priority;
import ats.domain.WaitingListEntry;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO28 Request Waiting List Placement (staff and a patient account) and CO20 addToWaitingList (UC1 7a):
// validation, what is stored, the log entry, restart, and no partial state after a failure.
class WaitingListPlacementTest {

    private static final String ROW = "SELECT p.patient_code || '|' || u.username || '|' || COALESCE(h.professional_code, '-') "
            + "|| '|' || COALESCE(m.name, '-') || '|' || COALESCE(s.service_code, '-') || '|' || COALESCE(w.from_date, '-') "
            + "|| '|' || COALESCE(w.to_date, '-') || '|' || w.reason || '|' || w.priority || '|' || w.status || '|' "
            + "|| w.date_requested FROM waiting_list_entries w JOIN patients p ON p.id = w.patient_id "
            + "JOIN user_accounts u ON u.id = w.added_by_user_id "
            + "LEFT JOIN healthcare_professionals h ON h.id = w.requested_professional_id "
            + "LEFT JOIN medical_specialties m ON m.id = w.requested_specialty_id "
            + "LEFT JOIN service_types s ON s.id = w.requested_service_type_id ORDER BY w.id";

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
    void staffPlacementIsStoredWithItsCriteriaLogAndSurvivesRestart() {
        WaitingListEntry w = app.console.requestWaitingListPlacement("PT1", "HP1", "Family Medicine", "ST1",
                Ward.DEC_1, Ward.DEC_3, "  Wants an earlier appointment  ", Priority.HIGH);
        assertEquals(WaitingListEntry.Status.WAITING, w.getStatus());
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 5), w.getDateRequested());
        assertEquals(List.of("PT1|admin|HP1|Family Medicine|ST1|2026-12-01|2026-12-03|Wants an earlier appointment|HIGH|"
                + "WAITING|2026-11-30T09:05:00"), app.rows(ROW));
        assertEquals(List.of("add to waiting list|WaitingListEntry|admin|PT1"), app.rows("SELECT l.action || '|' "
                + "|| l.record_type || '|' || u.username || '|' || p.patient_code FROM activity_log_entries l "
                + "JOIN user_accounts u ON u.id = l.performed_by_user_id JOIN patients p ON p.id = l.patient_id "
                + "WHERE l.action = 'add to waiting list'"));
        assertSame(w, app.reg().waitingList().find(w.getDbId()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));

        app = Ward.restart(app, "admin");
        WaitingListEntry back = app.reg().waitingList().find(w.getDbId());
        assertSame(app.reg().patients().find("PT1"), back.getPatient());
        assertSame(app.reg().professionals().find("HP1"), back.getRequestedProfessional());
        assertSame(app.reg().specialties().find("Family Medicine"), back.getRequestedSpecialty());
        assertSame(app.reg().serviceTypes().find("ST1"), back.getRequestedServiceType());
        assertSame(app.reg().users().find("admin"), back.getAddedBy());
        assertEquals(Ward.DEC_1, back.getFromDate());
        assertEquals(Ward.DEC_3, back.getToDate());
        assertEquals(Priority.HIGH, back.getPriority());
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 5), back.getDateRequested());
        assertEquals(WaitingListEntry.Status.WAITING, back.getStatus());
        assertEquals(List.of(back), app.console.getWaitingListOf("PT1"));
    }

    @Test
    void aProfessionalASpecialtyOrADateRangeAloneIsEnough() {
        assertTrue(Ward.place(app, "PT1", "HP2", "", "", null, null, Priority.ROUTINE, Clinic.NINE_05) > 0);
        assertTrue(Ward.place(app, "PT2", null, "Cardiology", null, null, null, Priority.URGENT, Clinic.NINE_05) > 0);
        assertTrue(Ward.place(app, "PT3", null, null, null, Ward.DEC_2, Ward.DEC_2, Priority.HIGH, Clinic.NINE_05) > 0);
        assertEquals(List.of("PT1|admin|HP2|-|-|-|-", "PT2|admin|-|Cardiology|-|-|-", "PT3|admin|-|-|-|2026-12-02|2026-12-02"),
                app.rows("SELECT p.patient_code || '|' || u.username || '|' || COALESCE(h.professional_code, '-') || '|' "
                        + "|| COALESCE(m.name, '-') || '|' || COALESCE(w.requested_service_type_id, '-') || '|' "
                        + "|| COALESCE(w.from_date, '-') || '|' || COALESCE(w.to_date, '-') FROM waiting_list_entries w "
                        + "JOIN patients p ON p.id = w.patient_id JOIN user_accounts u ON u.id = w.added_by_user_id "
                        + "LEFT JOIN healthcare_professionals h ON h.id = w.requested_professional_id "
                        + "LEFT JOIN medical_specialties m ON m.id = w.requested_specialty_id ORDER BY w.id"));
    }

    @Test
    void invalidRequestsAreRefusedAndStoreNothing() {
        assertEquals("give at least a professional, a specialty or a date range", message(() ->
                app.console.requestWaitingListPlacement("PT1", "", "", "ST1", null, null, "Soon", Priority.HIGH)));
        assertEquals("give both dates of the date range, or neither", message(() ->
                app.console.requestWaitingListPlacement("PT1", null, null, null, Ward.DEC_1, null, "Soon", Priority.HIGH)));
        assertEquals("the from date 2026-12-03 is after the to date 2026-12-01", message(() ->
                app.console.requestWaitingListPlacement("PT1", null, null, null, Ward.DEC_3, Ward.DEC_1, "Soon", Priority.HIGH)));
        assertEquals("the date range ends on 2026-11-20, which is past", message(() ->
                app.console.requestWaitingListPlacement("PT1", null, null, null, LocalDate.of(2026, 11, 10),
                        LocalDate.of(2026, 11, 20), "Soon", Priority.HIGH)));
        assertEquals("no patient with id PT9", message(() ->
                app.console.requestWaitingListPlacement("PT9", "HP1", null, null, null, null, "Soon", Priority.HIGH)));
        assertEquals("no clinic professional with id HP99", message(() ->
                app.console.requestWaitingListPlacement("PT1", "HP99", null, null, null, null, "Soon", Priority.HIGH)));
        assertEquals("no specialty Neurology", message(() ->
                app.console.requestWaitingListPlacement("PT1", null, "Neurology", null, null, null, "Soon", Priority.HIGH)));
        assertEquals("no service type with id ST9", message(() ->
                app.console.requestWaitingListPlacement("PT1", "HP1", null, "ST9", null, null, "Soon", Priority.HIGH)));
        assertTrue(message(() -> app.console.requestWaitingListPlacement("PT1", "HP1", null, "ST2", null, null, "Soon",
                Priority.HIGH)).endsWith("Tremblay does not provide Cardiology consultation"));
        assertEquals("the reason is required", message(() ->
                app.console.requestWaitingListPlacement("PT1", "HP1", null, null, null, null, "  ", Priority.HIGH)));
        assertEquals("the priority is required (URGENT, HIGH or ROUTINE)", message(() ->
                app.console.requestWaitingListPlacement("PT1", "HP1", null, null, null, null, "Soon", null)));

        app.console.switchUser("atremblay");
        assertEquals("access denied: a HEALTHCARE_PROFESSIONAL account cannot request a waiting list placement",
                message(() -> app.console.requestWaitingListPlacement("PT1", "HP1", null, null, null, null, "Soon",
                        Priority.HIGH)));
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries"));
        assertEquals(0, Ward.logs(app, "add to waiting list"));
        assertTrue(app.reg().waitingList().getAll().isEmpty());
    }

    @Test
    void aPatientAccountRequestsOnlyForItselfWithRoutinePriority() {
        Clinic.exec(file, "INSERT INTO user_accounts(username, role, patient_id) SELECT 'emilie', 'PATIENT', id "
                + "FROM patients WHERE patient_code = 'PT1'");
        app = Ward.restart(app, "emilie");
        WaitingListEntry w = app.console.requestWaitingListPlacement("PT1", "HP1", null, null, null, null,
                "Cannot come on Mondays", null);
        assertEquals(Priority.ROUTINE, w.getPriority());
        assertEquals("only administrative staff set the priority; a patient's request is ROUTINE", message(() ->
                app.console.requestWaitingListPlacement("PT1", "HP1", null, null, null, null, "Soon", Priority.URGENT)));
        String denied = "access denied: a patient account can request a waiting list placement only for its own patient";
        assertEquals(denied, message(() ->
                app.console.requestWaitingListPlacement("PT2", "HP1", null, null, null, null, "Soon", null)));
        assertEquals(denied, message(() ->
                app.console.requestWaitingListPlacement("PT9", "HP1", null, null, null, null, "Soon", null)));
        assertEquals(List.of(w), app.console.getWaitingListOf("PT1"));
        assertEquals("access denied: a patient account sees only its own waiting list entries",
                message(() -> app.console.getWaitingListOf("PT2")));
        assertEquals("access denied: only administrative staff can view the waiting list",
                message(() -> app.console.getWaitingList(false)));
        assertEquals("access denied: only administrative staff can change waiting list priorities",
                message(() -> app.console.updateWaitingListPriority(w.getDbId(), Priority.URGENT)));
        assertEquals(List.of("PT1|emilie|HP1|-|-|-|-|Cannot come on Mondays|ROUTINE|WAITING|2026-11-30T09:05:00"),
                app.rows(ROW));
        assertEquals(List.of("emilie"), app.rows("SELECT u.username FROM activity_log_entries l JOIN user_accounts u "
                + "ON u.id = l.performed_by_user_id WHERE l.action = 'add to waiting list'"));
    }

    @Test
    void co20PlacesTheUnfinishedBookingOnTheWaitingListWithoutSavingAnAppointment() {
        app.console.startNewBooking("PT2");
        assertEquals("no slots available", message(() -> app.console.specifyService("ST2", Ward.DEC_4, LocalDate.of(2026, 12, 5))));
        assertTrue(message(() -> app.console.addToWaitingList("No cardiology slot", Priority.URGENT, "HP1"))
                .endsWith("Tremblay does not provide Cardiology consultation"));
        WaitingListEntry w = app.console.addToWaitingList("No cardiology slot", Priority.URGENT, "HP2");
        assertEquals(List.of("PT2|admin|HP2|Cardiology|ST2|2026-12-04|2026-12-05|No cardiology slot|URGENT|WAITING|"
                + "2026-11-30T09:05:00"), app.rows(ROW));
        assertEquals(1, Ward.logs(app, "add to waiting list"));
        assertEquals("start a booking first", message(() -> app.console.selectTimeSlot("S0011")),
                "the unfinished booking was discarded");
        assertTrue(app.reg().appointments().getAll().isEmpty(), "no appointment in memory");
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900), "no number was used");
        assertEquals(WaitingListEntry.Status.WAITING, w.getStatus());

        // CO20 only after "no slots available"
        app.console.startNewBooking("PT3");
        app.console.specifyService("ST1", Ward.DEC_2, Ward.DEC_2);
        assertTrue(message(() -> app.console.addToWaitingList("x", Priority.HIGH, null)).startsWith(
                "a patient is added to the waiting list from a booking only when no slot was found"));
        app.console.cancelBooking();
        assertEquals(1, app.count("SELECT COUNT(*) FROM waiting_list_entries"));
    }

    @Test
    void failedSaveStoresNeitherTheEntryNorItsLog() {
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        assertThrows(PersistenceException.class, () -> app.console.requestWaitingListPlacement("PT1", "HP1", null, null,
                null, null, "Soon", Priority.HIGH));
        Clinic.dropTrigger(file);
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries"));
        assertTrue(app.reg().waitingList().getAll().isEmpty(), "memory was reloaded");

        // CO20: the booking stays unsaved too
        app.console.startNewBooking("PT2");
        assertThrows(Exception.class, () -> app.console.specifyService("ST2", Ward.DEC_4, Ward.DEC_4));
        Clinic.failOn(file, "BEFORE INSERT ON waiting_list_entries");
        assertThrows(PersistenceException.class, () -> app.console.addToWaitingList("No slot", Priority.HIGH, null));
        Clinic.dropTrigger(file);
        assertEquals(0, app.count("SELECT COUNT(*) FROM waiting_list_entries"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertNull(app.reg().waitingList().find(1));
        assertEquals(0, Ward.logs(app, "add to waiting list"));
    }
}
