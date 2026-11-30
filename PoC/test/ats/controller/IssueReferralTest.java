package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.DomainException;
import ats.domain.HealthcareProfessional;
import ats.domain.Priority;
import ats.domain.Referral;
import ats.domain.ReferralStatus;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// UC3 Issue Referral (CO14-CO19): who may issue, validation, the Draft that is never stored, the 6b
// warning, the stored Open referral and its number after a restart, and atomic failures.
class IssueReferralTest {

    private static final String REFERRAL_ROW = "SELECT r.referral_number || '|' || p.patient_code || '|' "
            + "|| i.professional_code || '|' || COALESCE(r.recorded_by_user_id, '-') || '|' "
            + "|| COALESCE(s.name, '-') || '|' || COALESCE(q.professional_code, '-') || '|' || r.clinical_reason || '|' "
            + "|| r.priority || '|' || r.status || '|' || r.date_issued FROM referrals r "
            + "JOIN patients p ON p.id = r.patient_id JOIN healthcare_professionals i ON i.id = r.issued_by_professional_id "
            + "LEFT JOIN medical_specialties s ON s.id = r.requested_specialty_id "
            + "LEFT JOIN healthcare_professionals q ON q.id = r.requested_professional_id ORDER BY r.id";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Desk.open(file);
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        TestApp.assertIntegrity(file);
    }

    private static String message(Runnable r) {
        return assertThrows(DomainException.class, r::run).getMessage();
    }

    private long referrals() {
        return app.count("SELECT COUNT(*) FROM referrals");
    }

    @Test
    void clinicProfessionalIssuesAnOpenReferralThatKeepsItsNumberAfterRestart() {
        app.console.switchUser("atremblay");
        assertTrue(app.console.startReferral("PT1").startsWith("PT1  Emilie Lavoie"));
        List<HealthcareProfessional> cardiologists = app.console.setRequestedSpecialty("Cardiology");
        assertEquals(List.of("HP2"), cardiologists.stream().map(HealthcareProfessional::getId).toList());
        app.console.enterReferralDetails("  Chest pain on exertion  ", Priority.HIGH);
        Referral draft = app.console.getCurrentReferral();
        assertEquals(ReferralStatus.DRAFT, draft.getStatus());
        assertNull(draft.getReferralNumber());
        assertEquals(0, referrals(), "a draft is not stored");

        assertTrue(app.console.submitReferral().startsWith("Referral R1 issued (OPEN)"));
        assertNull(app.console.getCurrentReferral());
        assertEquals(List.of("R1|PT1|HP1|-|Cardiology|-|Chest pain on exertion|HIGH|OPEN|2026-11-30"), app.rows(REFERRAL_ROW));
        assertEquals(List.of("issue referral|Referral|atremblay|PT1"), app.rows("SELECT l.action || '|' || l.record_type "
                + "|| '|' || u.username || '|' || p.patient_code FROM activity_log_entries l JOIN user_accounts u "
                + "ON u.id = l.performed_by_user_id JOIN patients p ON p.id = l.patient_id WHERE l.action = 'issue referral'"));
        assertSame(draft, app.reg().referrals().find("R1"));
        assertEquals(List.of(draft), app.reg().patients().find("PT1").getReferrals());

        app = Desk.restart(app, "atremblay");
        Referral r1 = app.reg().referrals().find("R1");
        assertEquals(ReferralStatus.OPEN, r1.getStatus());
        assertEquals(Priority.HIGH, r1.getPriority());
        assertSame(app.reg().professionals().find("HP1"), r1.getIssuedBy());
        assertSame(app.reg().specialties().find("Cardiology"), r1.getRequestedSpecialty());
        assertSame(r1, app.reg().patients().find("PT1").getReferrals().get(0));
        assertTrue(Desk.issue(app, "PT2", null, "HP2", "Murmur", Priority.ROUTINE).startsWith("Referral R2 issued"),
                "the number continues after a restart");
    }

    @Test
    void administrativeStaffCannotIssueReferrals() {
        String denied = "access denied: only a healthcare professional practising at the clinic can issue referrals";
        assertEquals(denied, message(() -> app.console.startReferral("PT1")));
        assertEquals(denied, message(() -> app.console.setRequestedSpecialty("Cardiology")));
        assertEquals(denied, message(() -> app.console.submitReferral()));
        assertNull(app.console.getCurrentReferral());
        assertEquals(0, referrals());
    }

    @Test
    void externalPhysicianCannotIssueAReferralThroughTheSystem() {
        app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null));
        assertTrue(message(() -> app.console.createProfessionalAccount("EP1", "lbergeron"))
                .endsWith("is an external physician; external physicians do not use the system and get no account"));
        assertTrue(message(() -> app.console.createProfessionalAccount("QC-12345", "lbergeron"))
                .contains("external physician"));
        assertEquals(List.of("admin", "atremblay", "mbouchard"), app.rows("SELECT username FROM user_accounts ORDER BY id"));

        // even an account inserted by hand for the external physician cannot issue a referral
        Clinic.exec(file, "INSERT INTO user_accounts(username, role, professional_id) SELECT 'lbergeron', "
                + "'HEALTHCARE_PROFESSIONAL', id FROM healthcare_professionals WHERE professional_code = 'EP1'");
        app = Desk.restart(app, "lbergeron");
        assertEquals("access denied: only a healthcare professional practising at the clinic can issue referrals",
                message(() -> app.console.startReferral("PT1")));
        assertEquals(1, referrals());
        Clinic.exec(file, "DELETE FROM user_accounts WHERE username = 'lbergeron'");
    }

    @Test
    void unknownPatientSpecialtyOrProfessionalIsRefused() {
        app.console.switchUser("atremblay");
        assertEquals("no patient with id PT9", message(() -> app.console.startReferral("PT9")));
        assertNull(app.console.getCurrentReferral());
        assertEquals("start a referral first", message(() -> app.console.setRequestedSpecialty("Cardiology")));

        app.console.startReferral("PT1");
        assertEquals("no specialty Neurology", message(() -> app.console.setRequestedSpecialty("Neurology")));
        assertEquals("no professional with id HP99", message(() -> app.console.setRequestedProfessional("HP99")));
        Referral draft = app.console.getCurrentReferral();
        assertNull(draft.getRequestedSpecialty());
        assertNull(draft.getRequestedProfessional());
        assertEquals(0, referrals());
    }

    @Test
    void specialtyNotOfferedAtTheClinicIsRefused() {
        Clinic.exec(file, "INSERT INTO medical_specialties(name) VALUES ('Neurology')");
        app = Desk.restart(app, "atremblay");
        app.console.startReferral("PT1");
        assertEquals("Neurology is not offered at the clinic (no professional practises it at a clinic location); "
                + "choose another specialty or cancel the referral", message(() -> app.console.setRequestedSpecialty("Neurology")));
        assertNull(app.console.getCurrentReferral().getRequestedSpecialty());
        app.console.setRequestedSpecialty("cardiology");   // another specialty, as in extension 4a
        assertEquals("Cardiology", app.console.getCurrentReferral().getRequestedSpecialty().getName());
    }

    @Test
    void missingClinicalReasonOrPriorityIsRefusedAndTheDraftStays() {
        app.console.switchUser("atremblay");
        app.console.startReferral("PT1");
        assertEquals("the referral is incomplete: a requested specialty or professional, the clinical reason, "
                + "the priority missing", message(() -> app.console.submitReferral()));
        app.console.setRequestedSpecialty("Cardiology");
        assertEquals("the clinical reason is required", message(() -> app.console.enterReferralDetails(" ", Priority.HIGH)));
        assertEquals("the priority is required (URGENT, HIGH or ROUTINE)",
                message(() -> app.console.enterReferralDetails("Chest pain", null)));
        assertEquals("the referral is incomplete: the clinical reason, the priority missing",
                message(() -> app.console.submitReferral()));
        assertEquals(0, referrals());
        assertNotNull(app.console.getCurrentReferral());

        app.console.enterReferralDetails("Chest pain", Priority.URGENT);   // corrected (6a resumes at step 5)
        assertTrue(app.console.submitReferral().startsWith("Referral R1 issued"));
    }

    @Test
    void abandonedDraftIsNotStoredAndUsesNoNumber() {
        app.console.switchUser("atremblay");
        app.console.startReferral("PT1");
        app.console.setRequestedSpecialty("Cardiology");
        app.console.enterReferralDetails("Chest pain", Priority.HIGH);
        app.console.cancelReferral();
        assertNull(app.console.getCurrentReferral());

        app.console.startReferral("PT2");   // a draft dropped by switching user
        app.console.switchUser("admin");
        app.console.switchUser("atremblay");
        assertNull(app.console.getCurrentReferral());
        assertEquals(0, referrals());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'issue referral'"));

        assertTrue(Desk.issue(app, "PT1", "Cardiology", null, "Chest pain", Priority.HIGH).startsWith("Referral R1 "));
    }

    @Test
    void referralForASpecificProfessionalOnly() {
        app.console.switchUser("atremblay");
        Desk.issue(app, "PT3", null, "HP2", "Second opinion", Priority.ROUTINE);
        assertEquals(List.of("R1|PT3|HP1|-|-|HP2|Second opinion|ROUTINE|OPEN|2026-11-30"), app.rows(REFERRAL_ROW));
    }

    @Test
    void activeReferralWarningDoesNotBlockAConfirmedSubmission() {
        app.console.switchUser("atremblay");
        Desk.issue(app, "PT1", "Cardiology", null, "Chest pain", Priority.HIGH);

        app.console.startReferral("PT1");
        app.console.setRequestedSpecialty("Cardiology");
        app.console.enterReferralDetails("Palpitations", Priority.URGENT);
        assertEquals(List.of("R1"), app.console.getSimilarActiveReferrals().stream().map(ReferralView::referralNumber).toList());
        ReferralWarning w = assertThrows(ReferralWarning.class, () -> app.console.submitReferral());
        assertTrue(w.getMessage().startsWith("the patient already has an active referral for this request:\n    R1  PT1"));
        assertEquals(1, referrals(), "the warning stores nothing");
        assertNotNull(app.console.getCurrentReferral(), "the draft is kept");

        assertTrue(app.console.submitReferral(true).startsWith("Referral R2 issued"), "submitted anyway (6b)");
        assertEquals(2, referrals());

        // another patient, or another specialty, gets no warning
        assertTrue(Desk.issue(app, "PT2", "Cardiology", null, "Chest pain", Priority.HIGH).startsWith("Referral R3"));
        assertTrue(Desk.issue(app, "PT1", "Dermatology", null, "Rash", Priority.ROUTINE).startsWith("Referral R4"));
    }

    @Test
    void databaseFailureStoresNoPartialReferralAndKeepsTheDraft() {
        app.console.switchUser("atremblay");
        app.console.startReferral("PT1");
        app.console.setRequestedSpecialty("Cardiology");
        app.console.setRequestedProfessional("HP2");
        app.console.enterReferralDetails("Chest pain", Priority.HIGH);

        Clinic.failOn(file, "BEFORE INSERT ON activity_log_entries");   // the referral row is written first
        assertThrows(PersistenceException.class, () -> app.console.submitReferral());
        assertEquals(0, referrals());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'issue referral'"));
        assertTrue(app.reg().referrals().getAll().isEmpty());
        Referral kept = app.console.getCurrentReferral();
        assertNotNull(kept, "the draft is kept so it can be corrected");
        assertEquals(ReferralStatus.DRAFT, kept.getStatus());
        assertNull(kept.getReferralNumber());
        assertSame(app.reg().specialties().find("Cardiology"), kept.getRequestedSpecialty(), "rebuilt on the reloaded data");
        assertSame(app.reg().professionals().find("HP2"), kept.getRequestedProfessional());
        assertEquals("Chest pain", kept.getClinicalReason());

        Clinic.dropTrigger(file);
        Clinic.failOn(file, "BEFORE INSERT ON referrals");
        assertThrows(PersistenceException.class, () -> app.console.submitReferral());
        assertEquals(0, referrals());

        Clinic.dropTrigger(file);
        assertTrue(app.console.submitReferral().startsWith("Referral R1 issued"), "no number was used by the failures");
        assertEquals(1, referrals());
    }
}
