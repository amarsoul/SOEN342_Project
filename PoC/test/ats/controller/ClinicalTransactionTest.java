package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.ActivityLogEntry;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.Consultation;
import ats.domain.DomainException;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Part H: every clinical operation is one transaction; after a failure memory is reloaded from the
// (rolled back) database. Failures are simulated with a temporary trigger added by "another program".
class ClinicalTransactionTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;
    private TestApp other;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Clinic.arrivedAndWithTremblay(file);
    }

    @AfterEach
    void stop() {
        if (other != null) {
            other.close();
        }
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    @Test
    void failedConsultationCreationLeavesNothing() {
        Clinic.failOn(file, "BEFORE INSERT ON consultations");
        assertThrows(PersistenceException.class, () -> app.console.startConsultation("A00001"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM consultations"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'open clinical record'"));
        assertNull(app.console.getCurrentConsultation());
        assertNull(app.reg().appointments().find("A00001").getConsultation());
        assertTrue(app.reg().patients().find("PT1").getClinicalRecord().getConsultations().isEmpty());

        Clinic.dropTrigger(file);
        app.console.startConsultation("A00001");
        assertEquals(1, app.count("SELECT COUNT(*) FROM consultations"));
    }

    @Test
    void failedDiagnosisLeavesNoPhantomDiagnosis() {
        app.console.startConsultation("A00001");
        app.console.addDiagnosis("R05", "Cough");
        Consultation before = app.console.getCurrentConsultation();
        Clinic.failOn(file, "BEFORE INSERT ON diagnoses");
        assertThrows(PersistenceException.class, () -> app.console.addDiagnosis("J06.9", "Acute upper respiratory infection"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM diagnoses"));
        Consultation now = app.console.getCurrentConsultation();
        assertNotNull(now, "the stored underway consultation is resumed after the reload");
        assertNotSame(before, now, "memory was rebuilt from the database");
        assertEquals(List.of("R05"), now.getDiagnoses().stream().map(d -> d.getCode()).toList());

        Clinic.dropTrigger(file);
        app.console.addDiagnosis("J06.9", "Acute upper respiratory infection");
        assertEquals(2, app.count("SELECT COUNT(*) FROM diagnoses"));
        assertEquals(2, app.console.getCurrentConsultation().getDiagnoses().size());
    }

    @Test
    void failedCompletionLeavesTheAppointmentArrived() {
        app.console.startConsultation("A00001");
        app.console.recordObservations("Fine");
        Clinic.failOn(file, "BEFORE UPDATE OF status ON appointments WHEN NEW.status = 'COMPLETED'");
        assertThrows(PersistenceException.class, () -> app.console.endConsultation("Some notes"));

        assertEquals("ARRIVED|-", app.rows("SELECT status || '|' || COALESCE(additional_notes, '-') FROM appointments "
                + "WHERE appointment_number = 'A00001'").get(0));
        assertEquals(1, app.count("SELECT COUNT(*) FROM consultations WHERE end_time IS NULL"), "end time rolled back");
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'record consultation'"));
        Appointment a = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.ARRIVED, a.getStatus());
        assertNull(a.getAdditionalNotes());
        assertTrue(a.getConsultation().isUnderway());
        assertEquals("Fine", app.console.getCurrentConsultation().getObservations());

        Clinic.dropTrigger(file);
        app.console.endConsultation("Some notes");
        assertEquals("COMPLETED|Some notes", app.rows("SELECT status || '|' || COALESCE(additional_notes, '-') "
                + "FROM appointments WHERE appointment_number = 'A00001'").get(0));
    }

    @Test
    void activityLogHoldsTheSuccessesAndTheDenials() {
        app.console.switchUser("sgagnon");
        assertThrows(DomainException.class, () -> app.console.startConsultation("A00001"));
        app.console.switchUser("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Fine");
        app.console.requestFollowUp("ST1", "2026-11-30 to 2026-12-31");
        assertThrows(DomainException.class, () -> app.console.requestFollowUp("ST9", "2026-11-30 to 2026-12-31"));
        app.console.endConsultation(null);
        app.console.viewConsultation("A00001");

        List<String> log = app.console.getStoredActivityLog().stream()
                .map(e -> e.action() + "/" + e.performedBy().getUsername()).toList();
        assertEquals(List.of("import availability/admin", "make availability/admin", "book appointment/admin",
                "book appointment/admin", "create user account/admin", "create user account/admin",
                "register arrival/admin", "access denied/sgagnon", "open clinical record/atremblay",
                "request follow-up appointment/atremblay", "record consultation/atremblay",
                "open clinical record/atremblay"), log);
        ActivityLogEntry denied = app.console.getStoredActivityLog().get(7);
        assertEquals("ClinicalRecord", denied.recordType());
        assertEquals("PT1", denied.concerns().getPatientId());
    }

    @Test
    void twoProgramsCannotCompleteTheSameConsultation() {
        app.console.startConsultation("A00001");
        other = TestApp.start(file);          // a second program on the same database
        ats.domain.SystemDate.setToday(Clinic.NOV_30);   // TestApp.start sets its own date
        other.console.switchUser("atremblay");
        other.console.startConsultation("A00001");   // resumes the stored consultation
        assertEquals(1, other.count("SELECT COUNT(*) FROM consultations"));

        other.console.recordObservations("Seen in room 2");
        app.console.recordObservations("Seen in room 1");
        app.console.endConsultation("first");
        String m = assertThrows(DomainException.class, () -> other.console.endConsultation("second")).getMessage();
        assertEquals("the consultation for appointment A00001 was already completed in another session", m);

        assertEquals("COMPLETED|first", app.rows("SELECT status || '|' || additional_notes FROM appointments "
                + "WHERE appointment_number = 'A00001'").get(0));
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'record consultation'"));
        assertEquals("Seen in room 1", app.rows("SELECT observations FROM consultations").get(0));
        assertEquals(AppointmentStatus.COMPLETED, other.reg().appointments().find("A00001").getStatus(),
                "the second program reloaded the stored state");
        assertNull(other.console.getCurrentConsultation());
        assertEquals("the consultation for appointment A00001 is already completed",
                assertThrows(DomainException.class, () -> other.console.startConsultation("A00001")).getMessage());
    }
}
