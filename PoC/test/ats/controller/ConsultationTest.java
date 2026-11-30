package ats.controller;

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
import ats.domain.Consultation;
import ats.domain.DomainException;
import ats.domain.SystemDate;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Parts C-F: UC2 Record Consultation (CO7-CO10, CO13) and the additional notes, with restarts.
class ConsultationTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Clinic.arrivedAndWithTremblay(file);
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

    // restart and continue as atremblay
    private void restart() {
        app.close();
        app = Clinic.open(file);
        app.console.switchUser("atremblay");
    }

    private String consultationRow() {
        return app.rows("SELECT consultation_date || '|' || start_time || '|' || COALESCE(end_time, '-') || '|' "
                + "|| COALESCE(observations, '-') || '|' || COALESCE(treatment_recommendations, '-') || '|' "
                + "|| COALESCE(follow_up_requirements, '-') FROM consultations").get(0);
    }

    private String appointmentRow() {
        return app.rows("SELECT status || '|' || COALESCE(additional_notes, '-') FROM appointments "
                + "WHERE appointment_number = 'A00001'").get(0);
    }

    @Test
    void startCreatesOneUnderwayConsultationInThePatientsRecord() {
        String summary = app.console.startConsultation("A00001");
        assertTrue(summary.contains("Appointment A00001: 2026-11-30 09:00-09:30, Family medicine consultation, ARRIVED"
                + " (arrived 09:05)"), summary);
        assertTrue(summary.contains("Earlier consultations: none"), summary);
        assertEquals("2026-11-30|09:05|-|-|-|-", consultationRow());
        Consultation c = app.console.getCurrentConsultation();
        Appointment a = app.reg().appointments().find("A00001");
        assertSame(c, a.getConsultation());
        assertSame(a.getPatient().getClinicalRecord(), c.getClinicalRecord());
        assertEquals(List.of(c), a.getPatient().getClinicalRecord().getConsultations());
        assertEquals(AppointmentStatus.ARRIVED, a.getStatus(), "starting does not complete anything");
    }

    @Test
    void startIsRefusedBeforeArrival() {
        app.console.switchUser("sgagnon");
        assertEquals("the patient has not arrived yet (appointment A00002 is CONFIRMED); register the arrival first",
                message(() -> app.console.startConsultation("A00002")));
        assertEquals(0, app.count("SELECT COUNT(*) FROM consultations"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action IN "
                + "('open clinical record', 'access denied')"));
        assertNull(app.console.getCurrentConsultation());
    }

    @Test
    void startIsRefusedOnAnotherDay() {
        SystemDate.setToday(Clinic.DEC_1);
        assertEquals("appointment A00001 is not scheduled for today (2026-12-01)",
                message(() -> app.console.startConsultation("A00001")));
        assertEquals(0, app.count("SELECT COUNT(*) FROM consultations"));
    }

    @Test
    void startingTwiceResumesTheSameConsultation() {
        app.console.startConsultation("A00001");
        Consultation first = app.console.getCurrentConsultation();
        app.console.startConsultation("A00001");
        assertSame(first, app.console.getCurrentConsultation());
        assertEquals(1, app.count("SELECT COUNT(*) FROM consultations"));
        assertEquals(2, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'open clinical record'"),
                "each opening of the record is logged");
    }

    @Test
    void interruptedConsultationIsResumedAfterRestart() {
        app.console.startConsultation("A00001");
        app.console.recordObservations("Cough for three days");
        app.console.addDiagnosis("J06.9", "Acute upper respiratory infection");
        restart();   // the program closed in the middle of the consultation

        Appointment a = app.reg().appointments().find("A00001");
        assertEquals(AppointmentStatus.ARRIVED, a.getStatus(), "an exit does not complete the appointment");
        assertTrue(a.getConsultation().isUnderway());
        String summary = app.console.startConsultation("A00001");
        assertTrue(summary.contains("(underway)") && summary.contains("Cough for three days")
                && summary.contains("J06.9 Acute upper respiratory infection"), summary);
        assertSame(a.getConsultation(), app.console.getCurrentConsultation());
        assertEquals(1, app.count("SELECT COUNT(*) FROM consultations"));
        app.console.endConsultation(null);
        assertEquals("COMPLETED|-", appointmentRow());
    }

    @Test
    void observationsReplaceTheEarlierOnesAndBlankIsRefused() {
        app.console.startConsultation("A00001");
        app.console.recordObservations("  First version  ");
        app.console.recordObservations("Second version");
        assertEquals("2026-11-30|09:05|-|Second version|-|-", consultationRow());
        assertEquals("the observations are empty", message(() -> app.console.recordObservations("   ")));
        assertEquals("Second version", app.console.getCurrentConsultation().getObservations());
        assertEquals("2026-11-30|09:05|-|Second version|-|-", consultationRow());
    }

    @Test
    void severalDiagnosesAreStoredInOrder() {
        app.console.startConsultation("A00001");
        app.console.addDiagnosis("J06.9", "Acute upper respiratory infection");
        app.console.addDiagnosis("R05", "Cough");
        assertEquals("the diagnosis code is required", message(() -> app.console.addDiagnosis(" ", "x")));
        assertEquals("the diagnosis description is required", message(() -> app.console.addDiagnosis("R50", "")));
        assertEquals(List.of("J06.9|Acute upper respiratory infection", "R05|Cough"),
                app.rows("SELECT code || '|' || description FROM diagnoses ORDER BY id"));
        assertEquals(2, app.console.getCurrentConsultation().getDiagnoses().size());
        restart();
        Consultation c = app.reg().appointments().find("A00001").getConsultation();
        assertEquals(List.of("J06.9", "R05"), c.getDiagnoses().stream().map(d -> d.getCode()).toList());
        assertSame(c, c.getDiagnoses().get(1).getConsultation());
    }

    @Test
    void recommendationsAreOptionalFieldsThatKeepEachOther() {
        app.console.startConsultation("A00001");
        app.console.recordRecommendations("Rest and fluids", "");
        assertEquals("2026-11-30|09:05|-|-|Rest and fluids|-", consultationRow());
        app.console.recordRecommendations(null, "Return in two weeks if no improvement");
        assertEquals("2026-11-30|09:05|-|-|Rest and fluids|Return in two weeks if no improvement", consultationRow());
        assertEquals("give a treatment recommendation or a follow-up requirement",
                message(() -> app.console.recordRecommendations(" ", null)));
    }

    @Test
    void completesWithObservationsOnly() {
        app.console.startConsultation("A00001");
        app.console.recordObservations("Routine check, nothing abnormal");
        SystemDate.setTime(LocalTime.of(9, 27, 41));
        String summary = app.console.endConsultation("");
        assertTrue(summary.startsWith("Consultation completed; appointment A00001 is COMPLETED."), summary);
        assertEquals("2026-11-30|09:05|09:27|Routine check, nothing abnormal|-|-", consultationRow());
        assertEquals("COMPLETED|-", appointmentRow());
        assertEquals(List.of("record consultation|Consultation|atremblay|PT1"),
                app.rows("SELECT l.action || '|' || l.record_type || '|' || u.username || '|' || p.patient_code "
                        + "FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                        + "JOIN patients p ON p.id = l.patient_id WHERE l.action = 'record consultation'"));
        assertNull(app.console.getCurrentConsultation());
        assertEquals(AppointmentStatus.COMPLETED, app.reg().appointments().find("A00001").getStatus());
    }

    @Test
    void completesWithADiagnosisOnly() {
        app.console.startConsultation("A00001");
        app.console.addDiagnosis("Z00.0", "General examination");
        app.console.endConsultation(null);
        assertEquals("2026-11-30|09:05|09:05|-|-|-", consultationRow());
        assertEquals("COMPLETED|-", appointmentRow());
    }

    @Test
    void completesWithAFollowUpRequirementOnly() {
        app.console.startConsultation("A00001");
        app.console.recordRecommendations("", "See again in a month");
        app.console.endConsultation(null);
        assertEquals("COMPLETED|-", appointmentRow());
    }

    @Test
    void emptyConsultationCannotBeCompleted() {
        app.console.startConsultation("A00001");
        String m = message(() -> app.console.endConsultation("notes alone are not a clinical entry"));
        assertTrue(m.startsWith("at least one clinical entry is required"), m);
        assertEquals("2026-11-30|09:05|-|-|-|-", consultationRow());
        assertEquals("ARRIVED|-", appointmentRow());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'record consultation'"));
        assertNotNull(app.console.getCurrentConsultation(), "the professional can still record something");
    }

    @Test
    void completedConsultationCannotBeCompletedOrStartedAgain() {
        app.console.startConsultation("A00001");
        app.console.recordObservations("Fine");
        app.console.endConsultation(null);
        assertEquals("start or resume a consultation first", message(() -> app.console.endConsultation(null)));
        assertEquals("the consultation for appointment A00001 is already completed",
                message(() -> app.console.startConsultation("A00001")));
        assertEquals("start or resume a consultation first", message(() -> app.console.recordObservations("more")));
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'record consultation'"));
    }

    @Test
    void unicodeMultilineNotesAreStoredRestoredAndNotOverwritten() {
        String notes = "Patiente pr\u00e9f\u00e8re le fran\u00e7ais \u2014 rappel \u00e0 14 h \u2713\nSecond line: \u8840\u538b 120/80\n\n  indented line";
        app.console.startConsultation("A00001");
        app.console.recordObservations("Stable");
        app.console.endConsultation("\n" + notes + "\n   ");
        assertEquals(notes, app.rows("SELECT additional_notes FROM appointments WHERE appointment_number = 'A00001'").get(0));

        // unrelated work afterwards: another arrival, a booking, an export, a restart
        app.console.switchUser("admin");
        Clinic.arrive(app, "PT2", "A00002");
        app.book("PT3", "ST1", Clinic.NOV_30, Clinic.NOV_30, "S0010");
        app.console.exportAvailability(tmp.resolve("export.csv").toString());
        restart();
        Appointment a = app.reg().appointments().find("A00001");
        assertEquals(notes, a.getAdditionalNotes());
        assertEquals(AppointmentStatus.COMPLETED, a.getStatus());
        assertTrue(app.console.viewConsultation("A00001").contains("pr\u00e9f\u00e8re le fran\u00e7ais"));
        assertEquals(notes, app.rows("SELECT additional_notes FROM appointments WHERE appointment_number = 'A00001'").get(0));
        assertEquals(1, app.count("SELECT COUNT(*) FROM appointments WHERE additional_notes IS NOT NULL"));
    }

    @Test
    void notesStoredEarlierAreNotReplacedByEmptyNotes() {
        // notes written earlier (for example by staff in a later workflow) stay when none are given now
        Clinic.exec(file, "UPDATE appointments SET additional_notes = 'Uninsured service' WHERE appointment_number = 'A00001'");
        app.console.startConsultation("A00001");
        app.console.recordObservations("Fine");
        app.console.endConsultation("   ");
        assertEquals("COMPLETED|Uninsured service", appointmentRow());
    }

    @Test
    void everythingIsRestoredWithTheSameIdentities() {
        app.console.startConsultation("A00001");
        app.console.recordObservations("Cough");
        app.console.addDiagnosis("R05", "Cough");
        app.console.recordRecommendations("Honey and rest", "Call if fever");
        app.console.endConsultation("Patient asked for a work note");
        long logs = app.count("SELECT COUNT(*) FROM activity_log_entries");
        restart();
        assertEquals(logs, app.count("SELECT COUNT(*) FROM activity_log_entries"), "loading logs nothing");

        Appointment a = app.reg().appointments().find("A00001");
        Consultation c = a.getConsultation();
        assertSame(app.reg().patients().find("PT1"), a.getPatient());
        assertSame(a.getPatient(), c.getPatient());
        assertSame(a.getPatient().getClinicalRecord(), c.getClinicalRecord());
        assertSame(a, c.getAppointment());
        assertEquals("CR1", c.getClinicalRecord().getRecordNumber());
        assertEquals(LocalTime.of(9, 5), c.getStartTime());
        assertEquals(LocalTime.of(9, 5), c.getEndTime());
        assertEquals("Cough", c.getObservations());
        assertEquals("Honey and rest", c.getTreatmentRecommendations());
        assertEquals("Call if fever", c.getFollowUpRequirements());
        assertEquals("Patient asked for a work note", a.getAdditionalNotes());
        assertEquals(List.of(c), c.getClinicalRecord().getHistory());
        assertFalse(c.isUnderway());
        assertEquals("A00003", app.reg().appointments().peekNextAppointmentNumber(), "no number was used by UC2");
    }
}
