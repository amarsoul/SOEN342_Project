package ats.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.ClinicalRecord;
import ats.domain.Consultation;
import ats.domain.Patient;
import ats.domain.Registries;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Part D: loading clinical records, consultations, diagnoses, arrival times, notes and follow-up links,
// including from a database made by the Task 3 program (no clinical rows, new columns NULL).
class ClinicalLoadingTest {

    @TempDir
    Path tmp;
    private Path file;

    @BeforeEach
    void task3Database() {
        file = tmp.resolve("ats.db");
        try (TestApp app = TestApp.start(file)) {
            app.importSample();
            app.book("PT1", "ST1", TestApp.NOV_30, TestApp.NOV_30, "S0009");   // A00001
        }
    }

    private void exec(String... sql) {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = c.createStatement()) {
            s.execute("PRAGMA foreign_keys = ON");
            for (String q : sql) {
                s.execute(q);
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private Registries load() {
        try (Database db = Database.openFile(file)) {
            return new DataLoader(db).load();
        }
    }

    @Test
    void task3DatabaseLoadsWithoutReset() {
        Registries reg = load();
        for (Patient p : reg.patients().getAll()) {
            ClinicalRecord cr = p.getClinicalRecord();
            assertSame(p, cr.getPatient());
            assertEquals("CR" + p.getPatientId().substring(2), cr.getRecordNumber());
            assertTrue(cr.getConsultations().isEmpty());
        }
        Appointment a = reg.appointments().find("A00001");
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
        assertNull(a.getArrivalTime());
        assertNull(a.getAdditionalNotes());
        assertNull(a.getConsultation());
        assertNull(a.getFollowUpOf());
    }

    @Test
    void clinicalRowsAreRestoredWithOneObjectPerRow() {
        exec("UPDATE appointments SET status = 'COMPLETED', arrival_time = '2026-11-30T08:55:12', "
                        + "additional_notes = 'Line 1' || char(10) || 'Line 2' WHERE appointment_number = 'A00001'",
                "INSERT INTO consultations(id, appointment_id, clinical_record_id, consultation_date, start_time, end_time, "
                        + "observations, treatment_recommendations, follow_up_requirements) "
                        + "SELECT 7, a.id, r.id, '2026-11-30', '09:02', '09:24', 'Obs', NULL, 'Check in a month' "
                        + "FROM appointments a JOIN clinical_records r ON r.patient_id = a.patient_id "
                        + "WHERE a.appointment_number = 'A00001'",
                "INSERT INTO diagnoses(consultation_id, code, description) VALUES (7, 'R05', 'Cough'), (7, 'J06.9', 'URI')",
                "INSERT INTO appointments(status, patient_id, booked_by_user_id, service_type_id, preferred_time_frame, "
                        + "follow_up_of_consultation_id) SELECT 'REQUESTED', patient_id, booked_by_user_id, service_type_id, "
                        + "'2026-12-28 to 2027-01-08', 7 FROM appointments WHERE appointment_number = 'A00001'");
        long logs = TestApp.count(file, "SELECT COUNT(*) FROM activity_log_entries");

        Registries reg = load();
        Patient pt1 = reg.patients().find("PT1");
        Appointment a = reg.appointments().find("A00001");
        Consultation c = a.getConsultation();
        assertSame(pt1, a.getPatient());
        assertSame(pt1.getClinicalRecord(), c.getClinicalRecord());
        assertSame(pt1, c.getPatient());
        assertSame(a, c.getAppointment());
        assertEquals(List.of(c), pt1.getClinicalRecord().getConsultations());
        assertEquals(LocalDate.of(2026, 11, 30), c.getDate());
        assertEquals(LocalTime.of(9, 2), c.getStartTime());
        assertEquals(LocalTime.of(9, 24), c.getEndTime());
        assertEquals("Obs", c.getObservations());
        assertNull(c.getTreatmentRecommendations());
        assertEquals("Check in a month", c.getFollowUpRequirements());
        assertEquals(List.of("R05", "J06.9"), c.getDiagnoses().stream().map(d -> d.getCode()).toList());
        assertEquals(LocalDateTime.of(2026, 11, 30, 8, 55, 12), a.getArrivalTime());
        assertEquals("Line 1\nLine 2", a.getAdditionalNotes());

        assertEquals(1, c.getFollowUps().size());
        Appointment fa = c.getFollowUps().get(0);
        assertSame(c, fa.getFollowUpOf());
        assertSame(pt1, fa.getPatient());
        assertNull(fa.getAppointmentNumber());
        assertEquals("A00002", reg.appointments().peekNextAppointmentNumber(), "no number from loading");
        assertEquals(logs, TestApp.count(file, "SELECT COUNT(*) FROM activity_log_entries"), "loading logs nothing");
    }

    @Test
    void consultationInAnotherPatientsRecordIsReported() {
        exec("UPDATE appointments SET status = 'ARRIVED' WHERE appointment_number = 'A00001'",
                "INSERT INTO consultations(appointment_id, clinical_record_id, consultation_date, start_time) "
                        + "SELECT a.id, (SELECT id FROM clinical_records WHERE record_number = 'CR2'), '2026-11-30', '09:02' "
                        + "FROM appointments a WHERE a.appointment_number = 'A00001'");
        PersistenceException e = assertThrows(PersistenceException.class, this::load);
        assertTrue(e.getMessage().contains("inconsistent database"), e.getMessage());
    }
}
