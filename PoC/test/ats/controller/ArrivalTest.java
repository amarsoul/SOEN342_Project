package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.DomainException;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Part B: Register Patient Arrival (search the patient, list today's appointments, select one).
class ArrivalTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Clinic.open(file);
        Clinic.prepare(app);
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

    private String stored(String number) {
        return app.rows("SELECT status || '|' || COALESCE(arrival_time, '-') FROM appointments WHERE appointment_number = '"
                + number + "'").get(0);
    }

    @Test
    void arrivalIsStoredWithItsTimeAndLogAndSurvivesRestart() {
        assertEquals(1, app.console.searchPatients("Lavoie").size());
        List<Appointment> today = app.console.findTodaysAppointments("PT1");
        assertEquals(List.of("A00001"), today.stream().map(Appointment::getAppointmentNumber).toList());
        assertEquals("Arrival registered for A00001 at 09:05", app.console.registerArrival("A00001"));

        assertEquals("ARRIVED|2026-11-30T09:05:00", stored("A00001"));
        assertEquals("CONFIRMED|-", stored("A00002"));
        assertEquals(List.of("register arrival|Appointment|admin|PT1"),
                app.rows("SELECT l.action || '|' || l.record_type || '|' || u.username || '|' || p.patient_code "
                        + "FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                        + "JOIN patients p ON p.id = l.patient_id WHERE l.action = 'register arrival'"));
        Appointment a = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.ARRIVED, a.getStatus());
        app.close();

        app = Clinic.open(file);
        Appointment again = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.ARRIVED, again.getStatus());
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 5), again.getArrivalTime());
        assertTrue(app.reg().timeSlots().find("S0009").getOccupant() == again, "still occupies its slot");
    }

    @Test
    void appointmentOfAnotherDayIsRefused() {
        assertEquals("A00003", app.book("PT1", "ST3", Clinic.DEC_1, Clinic.DEC_1, "S0012"));   // tomorrow
        assertEquals(1, app.console.findTodaysAppointments("PT1").size(), "tomorrow is not listed");
        String m = message(() -> app.console.registerArrival("A00003"));
        assertEquals("appointment A00003 is not scheduled for today (2026-11-30)", m);
        assertEquals("CONFIRMED|-", stored("A00003"));
        assertTrue(message(() -> app.console.findTodaysAppointments("PT3")).contains("no appointment today"));
    }

    @Test
    void appointmentOfAnotherPatientIsRefused() {
        app.console.findTodaysAppointments("PT1");
        assertEquals("appointment A00002 is not an appointment of PT1", message(() -> app.console.registerArrival("A00002")));
        assertEquals("CONFIRMED|-", stored("A00002"));
        assertTrue(message(() -> app.console.findTodaysAppointments("PT9")).contains("no patient"));
    }

    @Test
    void theListingStepIsRequired() {
        assertEquals("search the patient and list today's appointments first",
                message(() -> app.console.registerArrival("A00001")));
        assertEquals("CONFIRMED|-", stored("A00001"));
    }

    @Test
    void duplicateArrivalIsRefused() {
        Clinic.arrive(app, "PT1", "A00001");
        SystemDate9h20();
        app.console.findTodaysAppointments("PT1");
        assertEquals("the arrival for appointment A00001 is already registered",
                message(() -> app.console.registerArrival("A00001")));
        assertEquals("ARRIVED|2026-11-30T09:05:00", stored("A00001"), "first arrival time kept");
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'register arrival'"));
    }

    @Test
    void completedOrCancelledAppointmentsCannotArrive() {
        Clinic.arrive(app, "PT1", "A00001");
        app.console.switchUser("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Well");
        app.console.endConsultation(null);
        app.console.switchUser("admin");
        app.console.findTodaysAppointments("PT1");
        assertEquals("appointment A00001 is COMPLETED; only a confirmed appointment can be marked arrived",
                message(() -> app.console.registerArrival("A00001")));
        app.close();

        // there is no cancel workflow in this phase: another program cancels A00002 (slot freed, CO29)
        Clinic.exec(file, "UPDATE appointments SET status = 'CANCELLED', time_slot_id = NULL WHERE appointment_number = 'A00002'");
        app = Clinic.open(file);
        app.console.findTodaysAppointments("PT2");
        assertEquals("appointment A00002 is CANCELLED; only a confirmed appointment can be marked arrived",
                message(() -> app.console.registerArrival("A00002")));
        assertEquals("CANCELLED|-", stored("A00002"));
    }

    @Test
    void failedSaveLeavesTheAppointmentConfirmedInMemoryAndDatabase() {
        Clinic.failOn(file, "BEFORE UPDATE OF status ON appointments");
        app.console.findTodaysAppointments("PT1");
        PersistenceException e = assertThrows(PersistenceException.class, () -> app.console.registerArrival("A00001"));
        assertTrue(e.getMessage().contains("simulated failure"), e.getMessage());
        assertEquals("CONFIRMED|-", stored("A00001"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'register arrival'"));
        Appointment a = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus(), "memory was reloaded from the database");
        assertNull(a.getArrivalTime());

        Clinic.dropTrigger(file);
        Clinic.arrive(app, "PT1", "A00001");
        assertEquals("ARRIVED|2026-11-30T09:05:00", stored("A00001"));
    }

    @Test
    void anotherProgramArrivedItFirst() {
        app.console.findTodaysAppointments("PT1");
        Clinic.exec(file, "UPDATE appointments SET status = 'ARRIVED', arrival_time = '2026-11-30T09:01:00' "
                + "WHERE appointment_number = 'A00001'");
        assertEquals("appointment A00001 is no longer CONFIRMED", message(() -> app.console.registerArrival("A00001")));
        assertEquals("ARRIVED|2026-11-30T09:01:00", stored("A00001"), "the other program's time is kept");
        assertEquals(AppointmentStatus.ARRIVED, app.reg().appointments().find("A00001").getStatus());
    }

    private static void SystemDate9h20() {
        ats.domain.SystemDate.setTime(java.time.LocalTime.of(9, 20));
    }
}
