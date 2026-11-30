package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.DomainException;
import ats.domain.Role;
import ats.domain.UserAccount;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Part A: demo account selection, professional accounts, and role checks done by Console
// (not only by the menu). CO7 2a: denied clinical access is refused and logged.
class UserAccessTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Clinic.open(file);
        Clinic.prepare(app);   // import, make availability and two bookings, all as admin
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

    @Test
    void administrativeAccountStillDoesTheIterationTwoWork() {
        assertEquals("admin", app.console.getCurrentUser().getUsername());
        assertEquals(Role.ADMINISTRATIVE_STAFF, app.console.getCurrentUser().role());
        assertEquals(List.of("A00001|CONFIRMED", "A00002|CONFIRMED"),
                app.rows("SELECT appointment_number || '|' || status FROM appointments ORDER BY id"));
        assertEquals(15, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM availabilities"));
        assertEquals(15, app.console.exportAvailability(tmp.resolve("x.csv").toString()));
    }

    @Test
    void professionalAccountIsStoredAndSurvivesRestart() {
        assertEquals(List.of("admin|ADMINISTRATIVE_STAFF|null", "atremblay|HEALTHCARE_PROFESSIONAL|HP1",
                        "sgagnon|HEALTHCARE_PROFESSIONAL|HP3"),
                app.rows("SELECT u.username || '|' || u.role || '|' || COALESCE(h.professional_code, 'null') "
                        + "FROM user_accounts u LEFT JOIN healthcare_professionals h ON h.id = u.professional_id ORDER BY u.id"));
        assertEquals(5, app.count("SELECT COUNT(*) FROM healthcare_professionals"), "no second person was created");
        assertEquals(2, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'create user account'"));
        app.close();

        app = Clinic.open(file);
        UserAccount u = app.console.switchUser("ATREMBLAY");
        assertEquals("atremblay", u.getUsername());
        assertEquals(Role.HEALTHCARE_PROFESSIONAL, u.role());
        assertSame(app.reg().professionals().find("HP1"), u.getProfessional(), "the same professional object");
        assertSame(u, app.console.getCurrentUser());
    }

    @Test
    void csvImportAloneGivesNoProfessionalAnAccount() {
        assertEquals(1, TestApp.count(file, "SELECT COUNT(*) FROM user_accounts WHERE professional_id IS NULL"));
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM user_accounts u JOIN healthcare_professionals h "
                + "ON h.id = u.professional_id WHERE h.professional_code NOT IN ('HP1', 'HP3')"));
    }

    @Test
    void accountCreationIsValidatedAndRestricted() {
        long before = app.count("SELECT COUNT(*) FROM user_accounts");
        assertTrue(message(() -> app.console.createProfessionalAccount("HP1", "another")).contains("already has the account atremblay"));
        assertTrue(message(() -> app.console.createProfessionalAccount("HP2", "Admin")).contains("already used"));
        assertTrue(message(() -> app.console.createProfessionalAccount("HP2", "a b")).contains("3 to 30"));
        assertTrue(message(() -> app.console.createProfessionalAccount("HP99", "nobody")).contains("no professional"));
        app.console.switchUser("atremblay");
        assertTrue(message(() -> app.console.createProfessionalAccount("HP2", "mbouchard")).startsWith("access denied"));
        assertEquals(before, app.count("SELECT COUNT(*) FROM user_accounts"));
    }

    @Test
    void unknownAccountsCannotBeUsed() {
        assertTrue(message(() -> app.console.switchUser("nobody")).contains("no user account nobody"));
        assertThrows(DomainException.class, () -> app.console.switchUser(" "));
        assertEquals("admin", app.console.getCurrentUser().getUsername(), "the current user did not change");
        PersistenceException e = assertThrows(PersistenceException.class,
                () -> Console.open(app.db, "nobody"));
        assertTrue(e.getMessage().contains("no user account nobody"));
    }

    @Test
    void switchingUserDropsTheUnfinishedBooking() {
        app.console.startNewBooking("PT3");
        app.console.specifyService("ST1", Clinic.NOV_30, Clinic.NOV_30);
        app.console.selectTimeSlot("S0010");
        assertFalse(app.reg().timeSlots().find("S0010").isAvailable());
        app.console.switchUser("atremblay");
        assertTrue(app.reg().timeSlots().find("S0010").isAvailable(), "the held slot was released");
        app.console.switchUser("admin");
        assertTrue(message(() -> app.console.confirmAppointment()).contains("start a booking first"));
        assertEquals(2, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void controllerRefusesStaffWorkToAProfessional() {
        app.console.switchUser("atremblay");
        long logs = app.count("SELECT COUNT(*) FROM activity_log_entries");
        assertTrue(message(() -> app.importSample()).startsWith("access denied"));
        assertTrue(message(() -> app.console.exportAvailability(tmp.resolve("e.csv").toString())).startsWith("access denied"));
        assertTrue(message(() -> app.console.startNewBooking("PT1")).startsWith("access denied"));
        assertTrue(message(() -> app.console.startAvailability("HP1")).startsWith("access denied"));
        assertTrue(message(() -> app.console.findTodaysAppointments("PT1")).startsWith("access denied"));
        assertEquals(logs, app.count("SELECT COUNT(*) FROM activity_log_entries"));
        assertEquals(1, app.console.searchPatients("Lavoie").size(), "search patient is allowed (UC Search Patient)");
    }

    @Test
    void adminCannotStartAConsultation() {
        Clinic.arrive(app, "PT1", "A00001");
        String m = message(() -> app.console.startConsultation("A00001"));
        assertTrue(m.startsWith("access denied"), m);
        assertFalse(m.contains("Lavoie") || m.contains("CR1"), "no patient or record details: " + m);
        assertNull(app.console.getCurrentConsultation());
        assertEquals(0, app.count("SELECT COUNT(*) FROM consultations"));
        assertEquals(List.of("access denied|ClinicalRecord|admin|PT1"), deniedLog());
    }

    @Test
    void professionalCannotUseAnotherProfessionalsAppointment() {
        Clinic.arrive(app, "PT1", "A00001");
        app.console.switchUser("sgagnon");
        String m = message(() -> app.console.startConsultation("A00001"));
        assertTrue(m.startsWith("access denied"), m);
        assertEquals(0, app.count("SELECT COUNT(*) FROM consultations"));
        assertEquals(List.of("access denied|ClinicalRecord|sgagnon|PT1"), deniedLog());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'open clinical record'"));
    }

    @Test
    void assignedProfessionalCanStartTheConsultation() {
        Clinic.arrive(app, "PT1", "A00001");
        app.console.switchUser("atremblay");
        String summary = app.console.startConsultation("A00001");
        assertTrue(summary.startsWith("Clinical record CR1: PT1 Emilie Lavoie"), summary);
        assertEquals(1, app.count("SELECT COUNT(*) FROM consultations"));
        assertEquals(List.of("open clinical record|ClinicalRecord|atremblay|PT1"),
                app.rows("SELECT l.action || '|' || l.record_type || '|' || u.username || '|' || p.patient_code "
                        + "FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                        + "JOIN patients p ON p.id = l.patient_id WHERE l.action = 'open clinical record'"));
        assertTrue(deniedLog().isEmpty());
    }

    @Test
    void deniedViewRevealsNoClinicalContent() {
        Clinic.arrive(app, "PT1", "A00001");
        app.console.switchUser("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Confidential observation XYZ");
        app.console.endConsultation("Confidential note QRS");

        for (String user : List.of("admin", "sgagnon")) {
            app.console.switchUser(user);
            String m = message(() -> app.console.viewConsultation("A00001"));
            assertTrue(m.startsWith("access denied"), m);
            assertFalse(m.contains("XYZ") || m.contains("QRS"));
        }
        assertEquals(List.of("access denied|ClinicalRecord|admin|PT1", "access denied|ClinicalRecord|sgagnon|PT1"),
                deniedLog());
        app.console.switchUser("atremblay");
        String view = app.console.viewConsultation("A00001");
        assertTrue(view.contains("Confidential observation XYZ") && view.contains("Confidential note QRS"), view);
    }

    private List<String> deniedLog() {
        return app.rows("SELECT l.action || '|' || l.record_type || '|' || u.username || '|' || p.patient_code "
                + "FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                + "JOIN patients p ON p.id = l.patient_id WHERE l.action = 'access denied' ORDER BY l.id");
    }
}
