package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.ClinicalRecord;
import ats.domain.DomainException;
import ats.domain.Patient;
import ats.domain.Role;
import ats.domain.UserAccount;
import ats.persistence.PersistenceException;
import ats.persistence.Seeder;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Task 10: Register Patient (Administrative Staff; UC1 extension 3a). Synthetic patients only, on a
// temporary database. Set-up: Clinic.prepare (seeded PT1-PT3, imported slots, A00001 and A00002, the
// accounts admin, atremblay and sgagnon); today is 2026-11-30 at 09:05.
class RegisterPatientTest {

    private static final LocalDate BORN = LocalDate.of(1990, 5, 14);

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;
    private TestApp other;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Clinic.open(file);
        Clinic.prepare(app);
    }

    @AfterEach
    void stop() {
        if (other != null) {
            other.close();
        }
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
        // every patient has exactly one clinical record, numbered like the patient
        assertEquals(0, TestApp.count(file, "SELECT COUNT(*) FROM patients p WHERE (SELECT COUNT(*) FROM clinical_records r "
                + "WHERE r.patient_id = p.id AND r.record_number = 'CR' || SUBSTR(p.patient_code, 3)) <> 1"));
        assertEquals(TestApp.count(file, "SELECT COUNT(*) FROM patients"), TestApp.count(file, "SELECT COUNT(*) FROM clinical_records"));
    }

    private Console.PatientRegistration register(String first, String last, String insurance, String username) {
        return app.console.registerPatient(first, last, "438-555-0177", BORN, insurance, null, username);
    }

    // patients, clinical records, accounts and log entries stored (seen by a separate connection)
    private List<Long> stored() {
        return List.of(app.count("SELECT COUNT(*) FROM patients"), app.count("SELECT COUNT(*) FROM clinical_records"),
                app.count("SELECT COUNT(*) FROM user_accounts"), app.count("SELECT COUNT(*) FROM activity_log_entries"));
    }

    private static String message(Runnable r) {
        return assertThrows(DomainException.class, r::run).getMessage();
    }

    // ---------------------------------------------------------------- success

    @Test
    void registersThePatientWithAClinicalRecordAndALogEntry() {
        Console.PatientRegistration r = app.console.registerPatient("  Jeanne ", " Martel  ", "438-555-0177", BORN,
                "MARJ90051401", "12 Rue Fictive, Montreal", "");

        assertEquals("PT4", r.patientId());
        assertEquals("CR4", r.recordNumber());
        assertNull(r.username());
        assertTrue(r.summary().startsWith("Patient PT4 Jeanne Martel registered (born 1990-05-14). Clinical record CR4 opened."),
                r.summary());
        assertFalse(r.summary().contains("MARJ90051401"), "the full insurance number is not shown");
        assertTrue(r.summary().contains("**********01"), r.summary());
        assertTrue(r.summary().contains("No patient account was created."));

        assertEquals(List.of("PT4|Jeanne|Martel|438-555-0177|1990-05-14|12 Rue Fictive, Montreal|MARJ90051401"),
                app.rows("SELECT patient_code, first_name, last_name, phone, date_of_birth, address, insurance_number "
                        + "FROM patients WHERE patient_code = 'PT4'"));
        assertEquals(List.of("CR4|PT4|2026-11-30"), app.rows("SELECT r.record_number, p.patient_code, r.date_opened "
                + "FROM clinical_records r JOIN patients p ON p.id = r.patient_id WHERE p.patient_code = 'PT4'"));
        assertEquals(List.of("register patient|Patient|admin|PT4"), app.rows("SELECT l.action, l.record_type, u.username, "
                + "p.patient_code FROM activity_log_entries l JOIN user_accounts u ON u.id = l.performed_by_user_id "
                + "JOIN patients p ON p.id = l.patient_id WHERE p.patient_code = 'PT4'"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM user_accounts u JOIN patients p ON p.id = u.patient_id "
                + "WHERE p.patient_code = 'PT4'"));

        Patient p = app.reg().patients().find("PT4");
        assertNotNull(p);
        assertEquals("Jeanne", p.getFirstName());
        assertEquals("12 Rue Fictive, Montreal", p.getAddress());
        ClinicalRecord record = p.getClinicalRecord();
        assertEquals("CR4", record.getRecordNumber());
        assertSame(p, record.getPatient());
        assertNotNull(record.getDbId());
        assertTrue(record.getConsultations().isEmpty());
    }

    @Test
    void anOptionalPatientAccountIsCreatedForThisPatientOnly() {
        Console.PatientRegistration r = register("Jeanne", "Martel", null, " jmartel ");

        assertEquals("jmartel", r.username());
        assertTrue(r.summary().endsWith("Patient account jmartel created (demo account selector, no password)."), r.summary());
        // linked to the new patient, with the PATIENT role and nothing else
        assertEquals(List.of("jmartel|PATIENT|PT4|null|null"), app.rows("SELECT u.username, u.role, p.patient_code, "
                + "u.professional_id, u.staff_id FROM user_accounts u JOIN patients p ON p.id = u.patient_id "
                + "WHERE u.username = 'jmartel'"));
        assertEquals(List.of("create user account|UserAccount|PT4"), app.rows("SELECT l.action, l.record_type, "
                + "p.patient_code FROM activity_log_entries l JOIN patients p ON p.id = l.patient_id "
                + "WHERE l.action = 'create user account'"));

        UserAccount u = app.reg().users().find("JMARTEL");
        assertNotNull(u);
        assertEquals(Role.PATIENT, u.role());
        assertSame(app.reg().patients().find("PT4"), u.getPerson());

        // the demo selector works with it, and a patient sees only the patient options
        app.console.switchUser("jmartel");
        assertEquals(Role.PATIENT, app.console.getCurrentUser().role());
        assertSame(app.reg().patients().find("PT4"), app.console.getCurrentUser().getPerson());

        // after a restart the account still identifies the same patient
        app.close();
        app = Clinic.open(file);
        assertSame(app.reg().patients().find("PT4"), app.reg().users().find("jmartel").getPerson());
        assertEquals(Role.PATIENT, app.console.switchUser("jmartel").role());
    }

    @Test
    void aBlankUsernameRegistersThePatientWithoutAnAccount() {
        long accounts = app.count("SELECT COUNT(*) FROM user_accounts");
        assertNull(register("Jeanne", "Martel", null, "   ").username());
        assertNull(app.console.registerPatient("Paul", "Ouellet", null, BORN, null, null, null).username());
        assertEquals(accounts, app.count("SELECT COUNT(*) FROM user_accounts"));
        assertEquals(2, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'register patient'"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'create user account' "
                + "AND patient_id IS NOT NULL"));
    }

    // ---------------------------------------------------------------- roles

    @Test
    void bothAdministrativeRolesMayRegisterPatients() {
        assertEquals(Role.ADMINISTRATIVE_STAFF, app.console.getCurrentUser().role());
        assertEquals("PT4", register("Jeanne", "Martel", null, null).patientId());

        assertTrue(Seeder.addClinicAdministrator(app.db, "cadmin"));
        app.close();
        app = Clinic.open(file);
        app.console.switchUser("cadmin");
        assertEquals(Role.CLINIC_ADMINISTRATOR, app.console.getCurrentUser().role());
        assertEquals("PT5", register("Paul", "Ouellet", null, null).patientId());
        assertEquals(List.of("PT4|admin", "PT5|cadmin"), app.rows("SELECT p.patient_code, u.username FROM activity_log_entries l "
                + "JOIN patients p ON p.id = l.patient_id JOIN user_accounts u ON u.id = l.performed_by_user_id "
                + "WHERE l.action = 'register patient' ORDER BY l.id"));
    }

    @Test
    void professionalsAndPatientsAreRefusedByTheController() {
        register("Jeanne", "Martel", null, "jmartel");
        List<Long> before = stored();

        app.console.switchUser("atremblay");
        assertEquals("access denied: only administrative staff can register patients",
                message(() -> register("Paul", "Ouellet", null, null)));
        assertEquals("access denied: only administrative staff can register patients",
                message(() -> app.console.requirePatientRegistrationAccess()));

        app.console.switchUser("jmartel");
        assertEquals("access denied: only administrative staff can register patients",
                message(() -> register("Paul", "Ouellet", null, "pouellet")));
        assertEquals("access denied: only administrative staff can register patients",
                message(() -> app.console.registerPatient(null)));

        assertEquals(before, stored());
        assertNull(app.reg().patients().find("PT5"));
        assertNull(app.reg().users().find("pouellet"));
    }

    // ---------------------------------------------------------------- validation

    @Test
    void firstAndLastNamesAreRequiredAndTrimmed() {
        List<Long> before = stored();
        assertEquals("the first name is required", message(() -> register(null, "Martel", null, null)));
        assertEquals("the first name is required", message(() -> register("", "Martel", null, null)));
        assertEquals("the first name is required", message(() -> register("   ", "Martel", null, null)));
        assertEquals("the last name is required", message(() -> register("Jeanne", null, null, null)));
        assertEquals("the last name is required", message(() -> register("Jeanne", " \t ", null, null)));
        assertEquals("the last name has 1 to 50 letters, spaces, '.', apostrophes or '-'",
                message(() -> register("Jeanne", "Martel42", null, null)));
        assertEquals(before, stored());

        register("  Zoé-Anne ", "  O'Neil St-Pierre  ", null, null);
        assertEquals(List.of("Zoé-Anne|O'Neil St-Pierre"),
                app.rows("SELECT first_name, last_name FROM patients WHERE patient_code = 'PT4'"));
    }

    @Test
    void theDateOfBirthIsRequiredAndNotInTheFuture() {
        List<Long> before = stored();
        assertEquals("the date of birth is required",
                message(() -> app.console.registerPatient("Jeanne", "Martel", null, null, null, null, null)));
        assertEquals("the date of birth 2026-12-01 is in the future",
                message(() -> app.console.registerPatient("Jeanne", "Martel", null, Clinic.DEC_1, null, null, null)));
        assertEquals("the date of birth 1890-01-01 is more than 130 years ago", message(() ->
                app.console.registerPatient("Jeanne", "Martel", null, LocalDate.of(1890, 1, 1), null, null, null)));
        assertEquals(before, stored());

        // a baby born today is accepted
        assertEquals("PT4", app.console.registerPatient("Bebe", "Martel", null, Clinic.NOV_30, null, null, null).patientId());
    }

    @Test
    void phoneAddressAndInsuranceNumberAreOptionalAndStoredAsNull() {
        Console.PatientRegistration r = app.console.registerPatient("Jeanne", "Martel", "  ", BORN, "", "   ", null);
        assertEquals("PT4", r.patientId());
        assertTrue(r.summary().contains("No health insurance number recorded."));
        assertEquals(List.of("null|null|null"),
                app.rows("SELECT phone, address, insurance_number FROM patients WHERE patient_code = 'PT4'"));
        // "-" means no number, as in Patients.add; two patients without a number do not clash
        app.console.registerPatient("Paul", "Ouellet", null, BORN, "-", null, null);
        assertEquals(List.of("null|null|null"),
                app.rows("SELECT phone, address, insurance_number FROM patients WHERE patient_code = 'PT5'"));
        assertNull(app.reg().patients().find("PT5").getInsuranceNumber());

        // given values are trimmed and kept
        app.console.registerPatient("Lea", "Fortin", " (514) 555-0199 ", BORN, " PRIV-77 1234 ", " 5 Av. Exemple ", null);
        assertEquals(List.of("(514) 555-0199|5 Av. Exemple|PRIV-77 1234"),
                app.rows("SELECT phone, address, insurance_number FROM patients WHERE patient_code = 'PT6'"));

        // a malformed phone or insurance number is refused, not stored
        List<Long> before = stored();
        assertEquals("a phone number has at least 7 digits and only digits, spaces, '+', '(', ')', '.' or '-'",
                message(() -> app.console.registerPatient("Max", "Roy", "555-01", BORN, null, null, null)));
        assertEquals("a phone number has at least 7 digits and only digits, spaces, '+', '(', ')', '.' or '-'",
                message(() -> app.console.registerPatient("Max", "Roy", "call me", BORN, null, null, null)));
        assertEquals("a health insurance number has 1 to 30 letters, digits, spaces or '-'",
                message(() -> app.console.registerPatient("Max", "Roy", null, BORN, "AB#12", null, null)));
        assertEquals(before, stored());
    }

    @Test
    void aDuplicateInsuranceNumberIsRefused() {
        List<Long> before = stored();
        assertEquals("the health insurance number is already registered for patient PT1",
                message(() -> register("Jeanne", "Martel", "LAVE99010101", "jmartel")));
        assertEquals("the health insurance number is already registered for patient PT1",
                message(() -> register("Jeanne", "Martel", " lave99010101 ", null)));
        assertEquals(before, stored());

        register("Jeanne", "Martel", "MARJ90051401", null);
        assertEquals("the health insurance number is already registered for patient PT4",
                message(() -> register("Paul", "Ouellet", "marj90051401", null)));
        assertEquals(List.of("PT4"), app.rows("SELECT patient_code FROM patients WHERE patient_code > 'PT3' ORDER BY id"));
        assertNull(app.reg().users().find("jmartel"));
    }

    @Test
    void aDuplicateUsernameIsRefusedIgnoringCase() {
        register("Jeanne", "Martel", null, "jmartel");
        List<Long> before = stored();
        for (String taken : List.of("admin", "ADMIN", "aTremblay", "JMARTEL")) {
            assertEquals("the username " + taken + " is already used", message(() -> register("Paul", "Ouellet", null, taken)));
        }
        assertEquals("a username has 3 to 30 letters, digits, '.', '_' or '-'",
                message(() -> register("Paul", "Ouellet", null, "p o")));
        assertEquals(before, stored(), "no patient is registered when the account is refused");
        assertNull(app.reg().patients().find("PT5"));
    }

    // ---------------------------------------------------------------- numbering, restart, two programs

    @Test
    void patientCodesAreSequentialAndUnique() {
        assertEquals("PT4", register("Jeanne", "Martel", null, null).patientId());
        assertEquals("PT5", register("Paul", "Ouellet", null, null).patientId());
        assertEquals("CR6", register("Lea", "Fortin", null, null).recordNumber());
        assertEquals(List.of("PT1|CR1", "PT2|CR2", "PT3|CR3", "PT4|CR4", "PT5|CR5", "PT6|CR6"), app.rows(
                "SELECT p.patient_code, r.record_number FROM patients p JOIN clinical_records r ON r.patient_id = p.id ORDER BY p.id"));
        assertEquals(6, app.count("SELECT COUNT(DISTINCT patient_code) FROM patients"));
    }

    @Test
    void registeredPatientsSurviveARestartAndNumberingContinues() {
        app.console.registerPatient("Jeanne", "Martel", "438-555-0177", BORN, "MARJ90051401", "12 Rue Fictive", "jmartel");
        app.close();

        app = Clinic.open(file);
        Patient p = app.reg().patients().find("PT4");
        assertNotNull(p);
        assertEquals("CR4", p.getClinicalRecord().getRecordNumber());
        assertEquals("438-555-0177", p.getPhone());
        assertEquals("12 Rue Fictive", p.getAddress());
        assertEquals("MARJ90051401", p.getInsuranceNumber());
        assertSame(p, app.reg().users().find("jmartel").getPerson());
        assertEquals(List.of(p), app.console.searchPatients("Martel"));
        assertEquals("PT5", register("Paul", "Ouellet", null, null).patientId());
        assertEquals("the health insurance number is already registered for patient PT4",
                message(() -> register("Lea", "Fortin", "MARJ90051401", null)));
    }

    @Test
    void twoProgramsOnTheSameDatabaseNeverShareAPatientCode() {
        // two more programs, loaded now (they know PT1-PT3 only)
        other = Clinic.open(file);
        TestApp third = Clinic.open(file);
        try {
            assertEquals("PT4", register("Jeanne", "Martel", "MARJ90051401", "jmartel").patientId());

            // they do not know PT4 or jmartel: the username and the insurance number are checked against the
            // database inside their own transaction, and the refused program reloads its data
            assertNull(other.reg().patients().find("PT4"));
            assertNull(other.reg().users().find("jmartel"));
            assertEquals("the username JMartel is already used", assertThrows(DomainException.class,
                    () -> other.console.registerPatient("Paul", "Ouellet", null, BORN, null, null, "JMartel")).getMessage());
            assertNotNull(other.reg().patients().find("PT4"), "the refused program reloaded its data");
            assertNull(third.reg().patients().find("PT4"));
            assertEquals("the health insurance number is already registered for patient PT4", assertThrows(DomainException.class,
                    () -> third.console.registerPatient("Paul", "Ouellet", null, BORN, "marj90051401", null, null)).getMessage());
            assertEquals(4, app.count("SELECT COUNT(*) FROM patients"));
        } finally {
            third.close();
        }

        other.close();
        other = Clinic.open(file);
        // other is loaded with PT4; app registers PT5; other then gets PT6 and learns PT5
        assertEquals("PT5", register("Paul", "Ouellet", null, null).patientId());
        Console.PatientRegistration r = other.console.registerPatient("Lea", "Fortin", null, BORN, null, null, "lfortin");
        assertEquals("PT6", r.patientId());
        assertEquals("CR6", r.recordNumber());
        assertNotNull(other.reg().patients().find("PT5"), "reloaded after its commit");
        assertSame(other.reg().patients().find("PT6"), other.reg().users().find("lfortin").getPerson());
        assertEquals(List.of(other.reg().patients().find("PT5")), other.console.searchPatients("Ouellet"));

        // a patient stored by another program with a higher number (raw SQL) is never numbered twice
        Clinic.exec(file, "INSERT INTO patients(patient_code, first_name, last_name) VALUES ('PT9', 'Raw', 'Insert')");
        Clinic.exec(file, "INSERT INTO clinical_records(record_number, patient_id, date_opened) "
                + "SELECT 'CR9', id, '2026-11-30' FROM patients WHERE patient_code = 'PT9'");
        assertEquals("PT10", register("Max", "Roy", null, null).patientId());
        assertEquals(8, app.count("SELECT COUNT(DISTINCT patient_code) FROM patients"));   // PT1-PT6, PT9, PT10
        assertEquals(List.of(), app.rows("SELECT patient_code FROM patients GROUP BY patient_code HAVING COUNT(*) > 1"));
    }

    // ---------------------------------------------------------------- one transaction: rollback

    private void assertNothingLeftAfterFailure(List<Long> before, String username) {
        assertEquals(before, stored());
        assertNull(app.reg().patients().find("PT4"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM patients WHERE last_name = 'Martel'"));
        if (username != null) {
            assertNull(app.reg().users().find(username));
        }
        Clinic.dropTrigger(file);
        Console.PatientRegistration r = register("Jeanne", "Martel", "MARJ90051401", username);
        assertEquals("PT4", r.patientId(), "the number of the failed registration is used again, nothing is skipped");
        assertEquals("CR4", r.recordNumber());
    }

    @Test
    void aFailedPatientInsertLeavesNothing() {
        List<Long> before = stored();
        Clinic.failOn(file, "BEFORE INSERT ON patients");
        assertThrows(PersistenceException.class, () -> register("Jeanne", "Martel", "MARJ90051401", "jmartel"));
        assertNothingLeftAfterFailure(before, "jmartel");
    }

    @Test
    void aFailedClinicalRecordInsertLeavesNothing() {
        List<Long> before = stored();
        Clinic.failOn(file, "BEFORE INSERT ON clinical_records");
        assertThrows(PersistenceException.class, () -> register("Jeanne", "Martel", "MARJ90051401", "jmartel"));
        assertNothingLeftAfterFailure(before, "jmartel");
    }

    @Test
    void aFailedAccountInsertLeavesNothing() {
        List<Long> before = stored();
        Clinic.failOn(file, "BEFORE INSERT ON user_accounts");
        assertThrows(PersistenceException.class, () -> register("Jeanne", "Martel", "MARJ90051401", "jmartel"));
        assertNothingLeftAfterFailure(before, "jmartel");
        assertNotNull(app.reg().users().find("jmartel"));
    }

    @Test
    void aFailedActivityLogInsertLeavesNothing() {
        List<Long> before = stored();
        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");
        assertThrows(PersistenceException.class, () -> register("Jeanne", "Martel", "MARJ90051401", "jmartel"));
        assertNothingLeftAfterFailure(before, "jmartel");
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'register patient'"));
    }

    // ---------------------------------------------------------------- use in UC1

    @Test
    void theNewPatientIsImmediatelySearchable() {
        register("Jeanne", "Martel", "MARJ90051401", null);
        Patient p = app.reg().patients().find("PT4");
        for (String criteria : List.of("Martel", "jeanne", "Jeanne Martel", "1990-05-14", "4385550177", "438-555-0177",
                "marj90051401")) {
            assertEquals(List.of(p), app.console.searchPatients(criteria), criteria);
        }
        // a healthcare professional finds the patient too (Search Patient is shared)
        app.console.switchUser("atremblay");
        assertEquals(List.of(p), app.console.searchPatients("Martel"));
    }

    @Test
    void theNewPatientCanBeBookedThroughUc1() {
        String id = register("Jeanne", "Martel", null, null).patientId();
        assertEquals(id, app.console.searchPatients("Martel").get(0).getPatientId());
        assertEquals("A00003", app.book(id, "ST1", Clinic.NOV_30, Clinic.NOV_30, "S0010"));
        assertEquals(List.of("A00003|CONFIRMED|PT4|S0010"), app.rows("SELECT a.appointment_number, a.status, p.patient_code, "
                + "t.slot_code FROM appointments a JOIN patients p ON p.id = a.patient_id "
                + "JOIN time_slots t ON t.id = a.time_slot_id WHERE a.appointment_number = 'A00003'"));
        assertSame(app.reg().patients().find("PT4"), app.reg().appointments().find("A00003").getPatient());

        // and after a restart
        app.close();
        app = Clinic.open(file);
        assertEquals("PT4", app.reg().appointments().find("A00003").getPatient().getPatientId());
    }
}
