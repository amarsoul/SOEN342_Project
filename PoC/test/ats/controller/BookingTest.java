package ats.controller;

import static ats.TestApp.NOV_30;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.DomainException;
import ats.domain.TimeSlot;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

// D. UC1 booking (CO1-CO6) with the database: T1 confirmation, D-19 session state, the CO4 date-range
// fix, re-checks against the database, rollback recovery and two programs on one file.
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class BookingTest {

    private static final LocalDate DEC_7 = LocalDate.of(2026, 12, 7);

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = TestApp.start(file);
        assertEquals(14, app.importSample().imported());
    }

    @AfterEach
    void stop() {
        app.close();
        TestApp.assertIntegrity(file);
    }

    @Test
    void confirmedBookingIsStoredWithItsRelationships() {
        Console c = app.console;
        assertEquals(1, c.searchPatients("Lavoie").size());
        c.startNewBooking("PT1");
        List<TimeSlot> slots = c.specifyService("ST1", NOV_30, NOV_30);
        assertEquals(List.of("S0009", "S0010"), slots.stream().map(TimeSlot::getId).toList());
        c.selectTimeSlot("S0009");
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"), "nothing is stored before CO5");

        assertEquals("A00001", c.confirmAppointment());
        assertEquals(List.of("A00001|CONFIRMED|PT1|admin|ST1|HP1|S0009|2026-11-30|09:00|09:30|2026-11-30 to 2026-11-30"),
                app.rows("SELECT a.appointment_number, a.status, p.patient_code, u.username, s.service_code, "
                        + "h.professional_code, t.slot_code, a.appointment_date, a.start_time, a.end_time, a.preferred_time_frame "
                        + "FROM appointments a JOIN patients p ON p.id = a.patient_id JOIN user_accounts u ON u.id = a.booked_by_user_id "
                        + "JOIN service_types s ON s.id = a.service_type_id JOIN healthcare_professionals h ON h.id = a.professional_id "
                        + "JOIN time_slots t ON t.id = a.time_slot_id"));
        assertEquals(List.of("search patients|Patient|admin|null", "book appointment|Appointment|admin|PT1"),
                app.rows("SELECT l.action, l.record_type, u.username, p.patient_code FROM activity_log_entries l "
                        + "JOIN user_accounts u ON u.id = l.performed_by_user_id LEFT JOIN patients p ON p.id = l.patient_id "
                        + "WHERE l.action <> 'import availability' ORDER BY l.id"));
        Appointment a = app.reg().appointments().getConfirmed().get(0);
        assertNotNull(a.getDbId());
        assertFalse(app.reg().timeSlots().find("S0009").isAvailable());
    }

    @Test
    void abandonedBookingLeavesNothing() {
        Console c = app.console;
        c.startNewBooking("PT1");
        c.specifyService("ST1", NOV_30, NOV_30);
        c.selectTimeSlot("S0009");
        assertFalse(app.reg().timeSlots().find("S0009").isAvailable(), "held in memory while the user decides");
        c.cancelBooking();

        TimeSlot s9 = app.reg().timeSlots().find("S0009");
        assertTrue(s9.isAvailable());
        assertNull(s9.getOccupant());
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertTrue(app.reg().appointments().getAll().isEmpty());
        assertThrows(DomainException.class, c::confirmAppointment, "no booking any more");
    }

    @Test
    void bookingInterruptedByAnExitDoesNotHoldTheSlot() {
        app.console.startNewBooking("PT1");
        app.console.specifyService("ST1", NOV_30, NOV_30);
        app.console.selectTimeSlot("S0009");
        app.close();                      // the program stops in the middle of UC1
        app = TestApp.start(file);
        assertTrue(app.reg().timeSlots().find("S0009").isAvailable());
        assertEquals("A00001", app.book("PT1", "ST1", NOV_30, NOV_30, "S0009"));
    }

    // ------------------------------------------------------------------ CO4 date-range defect

    @Test
    void slotOutsideTheRequestedDatesIsRefused() {
        // a matching free slot on 7 December, besides the 30 November ones
        app.console.importAvailability(TestApp.writeCsv(tmp, "dec7.csv",
                "First Name,Last Name,Title,Specialty,Date,Start,End",
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-12-07,09:00,09:30").toString());
        TimeSlot dec7 = app.reg().timeSlots().find("S0015");
        assertEquals(DEC_7, dec7.getDate());

        Console c = app.console;
        c.startNewBooking("PT1");
        List<TimeSlot> proposed = c.specifyService("ST1", NOV_30, NOV_30);
        assertFalse(proposed.contains(dec7));

        DomainException e = assertThrows(DomainException.class, () -> c.selectTimeSlot("S0015"));
        assertTrue(e.getMessage().contains("not in the proposed list"), e.getMessage());
        assertTrue(dec7.isAvailable(), "the 7 December slot is not held");
        assertNull(dec7.getOccupant());
        assertThrows(DomainException.class, c::confirmAppointment, "nothing selected, nothing to confirm");
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointment_resources"));

        // a slot of the proposed list is still accepted
        c.selectTimeSlot("S0009");
        assertEquals("A00001", c.confirmAppointment());
        assertTrue(dec7.isAvailable());
        assertEquals(List.of("S0009"), app.rows("SELECT t.slot_code FROM appointments a JOIN time_slots t ON t.id = a.time_slot_id"));
    }

    @Test
    void proposalsAreClearedByANewRequestAndByCancel() {
        Console c = app.console;
        c.startNewBooking("PT1");
        c.specifyService("ST1", NOV_30, NOV_30);   // S0009, S0010
        c.specifyService("ST3", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1));   // S0012 only
        assertThrows(DomainException.class, () -> c.selectTimeSlot("S0009"));
        c.cancelBooking();
        c.startNewBooking("PT1");
        assertThrows(DomainException.class, () -> c.selectTimeSlot("S0012"), "a new booking has no proposals yet");
    }

    @Test
    void proposedSlotTakenSinceIsRefusedByTheRecheck() {
        Console c = app.console;
        c.startNewBooking("PT1");
        c.specifyService("ST1", NOV_30, NOV_30);
        app.reg().timeSlots().find("S0009").hold();   // taken since the list was shown
        DomainException e = assertThrows(DomainException.class, () -> c.selectTimeSlot("S0009"));
        assertEquals("slot no longer available", e.getMessage());
    }

    // ------------------------------------------------------------------ two programs, one file

    @Test
    void slotBookedByAnotherProgramAfterListingIsRefusedAtConfirm() {
        try (TestApp other = TestApp.start(file)) {
            Console c = app.console;
            c.startNewBooking("PT1");
            c.specifyService("ST1", NOV_30, NOV_30);
            c.selectTimeSlot("S0009");                    // this program holds S0009 in memory only

            assertEquals("A00001", other.book("PT2", "ST1", NOV_30, NOV_30, "S0009"));

            DomainException e = assertThrows(DomainException.class, c::confirmAppointment);
            assertEquals("slot no longer available", e.getMessage());
            // the registries were reloaded: this program now sees the other booking
            TimeSlot s9 = app.reg().timeSlots().find("S0009");
            assertFalse(s9.isAvailable());
            assertEquals("A00001", s9.getOccupant().getAppointmentNumber());
            assertSame(app.reg().patients().find("PT2"), s9.getOccupant().getPatient());
            // and continues with the right number
            assertEquals("A00002", app.book("PT1", "ST1", NOV_30, NOV_30, "S0010"));
        }
        assertEquals(List.of("A00001|PT2|S0009", "A00002|PT1|S0010"), app.rows("SELECT a.appointment_number, p.patient_code, "
                + "t.slot_code FROM appointments a JOIN patients p ON p.id = a.patient_id JOIN time_slots t ON t.id = a.time_slot_id "
                + "ORDER BY a.id"));
    }

    @Test
    void twoSimultaneousConfirmationsOfOneSlot() throws Exception {
        app.close();
        CyclicBarrier ready = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> program = () -> {
                // each program has its own connection, opened in its own thread
                try (TestApp p = TestApp.start(file)) {
                    p.console.startNewBooking("PT1");
                    p.console.specifyService("ST1", NOV_30, NOV_30);
                    p.console.selectTimeSlot("S0009");
                    ready.await(10, TimeUnit.SECONDS);
                    try {
                        return "ok " + p.console.confirmAppointment();
                    } catch (DomainException e) {
                        return "refused " + e.getMessage();
                    }
                }
            };
            Future<String> a = pool.submit(program);
            Future<String> b = pool.submit(program);
            List<String> results = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter(r -> r.equals("ok A00001")).count(), results.toString());
            assertEquals(1, results.stream().filter(r -> r.equals("refused slot no longer available")).count(), results.toString());
        } finally {
            pool.shutdownNow();
        }
        app = TestApp.start(file);
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'book appointment'"));
    }

    // ------------------------------------------------------------------ rollback recovery

    @Test
    void failedConfirmationLeavesMemoryAndDatabaseConsistent() throws SQLException {
        // another program used number A00001 (on S0010) without this program knowing
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = raw.createStatement()) {
            s.execute("INSERT INTO appointments(appointment_number, status, patient_id, booked_by_user_id, service_type_id, "
                    + "professional_id, time_slot_id, appointment_date, start_time, end_time) "
                    + "SELECT 'A00001', 'CONFIRMED', 2, 1, 1, t.professional_id, t.id, t.slot_date, t.start_time, t.end_time "
                    + "FROM time_slots t WHERE t.slot_code = 'S0010'");
        }
        long logBefore = app.count("SELECT COUNT(*) FROM activity_log_entries");
        Console c = app.console;
        c.startNewBooking("PT1");
        c.specifyService("ST1", NOV_30, NOV_30);
        c.selectTimeSlot("S0009");
        RuntimeException e = assertThrows(RuntimeException.class, c::confirmAppointment);   // UNIQUE(appointment_number)
        assertTrue(e.getMessage().contains("A00001"), e.getMessage());

        // database: nothing of the failed booking, no success log
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(logBefore, app.count("SELECT COUNT(*) FROM activity_log_entries"));
        // memory: reloaded from the database, no phantom confirmed appointment, S0009 free again
        assertEquals(List.of("A00001"), app.reg().appointments().getConfirmed().stream()
                .map(Appointment::getAppointmentNumber).toList());
        assertTrue(app.reg().timeSlots().find("S0009").isAvailable());
        assertFalse(app.reg().timeSlots().find("S0010").isAvailable());
        assertThrows(DomainException.class, c::confirmAppointment, "the failed booking was discarded");
        // and the counter continues after the stored number
        assertEquals("A00002", app.book("PT1", "ST1", NOV_30, NOV_30, "S0009"));
    }
}
