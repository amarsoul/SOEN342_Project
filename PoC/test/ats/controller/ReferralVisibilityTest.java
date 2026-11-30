package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.DomainException;
import ats.domain.Priority;
import ats.domain.ReferralStatus;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Task 5 review corrections. 1: a referral listing gives staff what they need to schedule (priority,
// request, status, referring professional, appointments) but never the clinical reason; a professional
// reads it only for a referral they issued, that requests them, or that is booked with them.
// 2: an address typed for a recorded external physician who has none is refused, never dropped.
class ReferralVisibilityTest {

    private static final String REASON = "Chest pain on exertion";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Desk.open(file);
        app.console.createProfessionalAccount("HP3", "sgagnon");
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        TestApp.assertIntegrity(file);
    }

    private void issueAs(String user, String patientId, String specialty, String professionalId, String reason) {
        app.console.switchUser(user);
        Desk.issue(app, patientId, specialty, professionalId, reason, Priority.HIGH);
    }

    private ReferralView only(String user, String patientId) {
        app.console.switchUser(user);
        List<ReferralView> views = app.console.getReferralsOf(patientId);
        assertEquals(1, views.size());
        return views.get(0);
    }

    private void bookCardiologyAsAdmin(String patientId) {
        app.console.switchUser("admin");
        app.console.startNewBooking(patientId);
        app.console.specifyService("ST2", Desk.DEC_1, Desk.DEC_1);
        assertTrue(app.console.selectTimeSlot(Desk.BOUCHARD_SLOT).contains("Referral: R1, priority HIGH"),
                "staff still see the priority when booking");
        app.console.confirmAppointment();
    }

    @Test
    void administrativeStaffSeeTheSchedulingDetailsButNotTheClinicalReason() {
        issueAs("atremblay", "PT2", "Cardiology", null, REASON);
        bookCardiologyAsAdmin("PT2");

        ReferralView v = only("admin", "PT2");
        assertEquals("R1", v.referralNumber());
        assertEquals("PT2", v.patientId());
        assertEquals("Olivier Cote", v.patientName());
        assertEquals("Cardiology", v.request());
        assertEquals(Priority.HIGH, v.priority());
        assertEquals(ReferralStatus.SCHEDULED, v.status());
        assertTrue(v.referredBy().endsWith("Tremblay"));
        assertFalse(v.referredByExternalPhysician());
        assertEquals(List.of("A00001 (2026-12-01, CONFIRMED)"), v.appointments());
        assertNull(v.clinicalReason());
        assertFalse(v.showsClinicalReason());
        assertTrue(v.description().startsWith("R1  PT2 Olivier Cote -> Cardiology, priority HIGH, referred by "));
        assertFalse(v.description().contains(REASON));
        assertFalse(v.description().contains("reason"));

        // the same after a restart (the views are built from the reloaded referral)
        app = Desk.restart(app, "admin");
        assertNull(app.console.getReferralsOf("PT2").get(0).clinicalReason());
    }

    @Test
    void externalReferralIsTranscribedButItsReasonIsNotListedToStaff() {
        // staff enter the reason from the received referral; it is stored and echoed once to confirm it
        String recorded = app.console.recordExternalReferral(Desk.fromBergeron("PT3", "Cardiology", null));
        assertTrue(recorded.contains("reason: Palpitations and shortness of breath"));
        assertEquals(List.of("Palpitations and shortness of breath"),
                app.rows("SELECT clinical_reason FROM referrals WHERE referral_number = 'R1'"));

        // later listings do not show it, even to the staff member who recorded it
        ReferralView v = only("admin", "PT3");
        assertNull(v.clinicalReason());
        assertTrue(v.referredByExternalPhysician());
        assertEquals("Louise Bergeron", v.referredBy());
        assertEquals("admin", v.recordedBy());
        assertEquals(Priority.URGENT, v.priority());
        assertFalse(v.description().contains("Palpitations"));

        // a professional with no part in it does not get it; Dr. Bouchard does once it is booked with him
        assertNull(only("sgagnon", "PT3").clinicalReason());
        assertNull(only("mbouchard", "PT3").clinicalReason(), "practising the specialty is not enough");
        app.console.switchUser("admin");
        app.console.startNewBooking("PT3");
        app.console.specifyService("ST2", Desk.DEC_1, Desk.DEC_1);
        app.console.selectTimeSlot(Desk.BOUCHARD_SLOT);
        app.console.confirmAppointment();
        assertEquals("Palpitations and shortness of breath", only("mbouchard", "PT3").clinicalReason());
        assertNull(only("admin", "PT3").clinicalReason());
    }

    @Test
    void onlyTheReferringOrReceivingProfessionalReadsTheClinicalReason() {
        issueAs("atremblay", "PT2", "Cardiology", null, REASON);

        assertEquals(REASON, only("atremblay", "PT2").clinicalReason(), "the referring professional");
        assertTrue(only("atremblay", "PT2").description().contains("reason: " + REASON));
        assertNull(only("sgagnon", "PT2").clinicalReason(), "an unrelated professional");
        assertFalse(only("sgagnon", "PT2").description().contains(REASON));
        assertNull(only("mbouchard", "PT2").clinicalReason(), "not booked with Dr. Bouchard yet");

        bookCardiologyAsAdmin("PT2");
        assertEquals(REASON, only("mbouchard", "PT2").clinicalReason(), "the receiving professional");
        assertNull(only("sgagnon", "PT2").clinicalReason());

        // a referral that requests a professional by name: that professional reads it
        issueAs("atremblay", "PT1", null, "HP3", "Wound care follow-up");
        assertEquals("Wound care follow-up", only("sgagnon", "PT1").clinicalReason());
        assertNull(only("mbouchard", "PT1").clinicalReason());
        assertNull(only("admin", "PT1").clinicalReason());
    }

    @Test
    void duplicateWarningDoesNotRevealAnotherProfessionalsClinicalReason() {
        issueAs("atremblay", "PT1", "Cardiology", null, REASON);

        app.console.switchUser("mbouchard");
        app.console.startReferral("PT1");
        app.console.setRequestedSpecialty("Cardiology");
        app.console.enterReferralDetails("Murmur", Priority.ROUTINE);
        List<ReferralView> similar = app.console.getSimilarActiveReferrals();
        assertEquals(List.of("R1"), similar.stream().map(ReferralView::referralNumber).toList());
        assertNull(similar.get(0).clinicalReason());
        ReferralWarning w = assertThrows(ReferralWarning.class, () -> app.console.submitReferral());
        assertTrue(w.getMessage().contains("R1  PT1 Emilie Lavoie -> Cardiology, priority HIGH, referred by "));
        assertFalse(w.getMessage().contains(REASON));
        assertNull(w.getActiveReferrals().get(0).clinicalReason());

        // the warning still works: submitted anyway after it
        assertTrue(app.console.submitReferral(true).startsWith("Referral R2 issued"));
        assertEquals(2, app.count("SELECT COUNT(*) FROM referrals"));
    }

    @Test
    void listingIsRefusedToAccountsWithoutStaffOrProfessionalRole() {
        Clinic.exec(file, "INSERT INTO user_accounts(username, role, patient_id) SELECT 'pt1', 'PATIENT', id "
                + "FROM patients WHERE patient_code = 'PT1'");
        issueAs("atremblay", "PT1", "Cardiology", null, REASON);
        app = Desk.restart(app, "pt1");
        assertEquals("access denied: a PATIENT account cannot view referrals",
                assertThrows(DomainException.class, () -> app.console.getReferralsOf("PT1")).getMessage());
    }

    @Test
    void addressGivenForAPhysicianRecordedWithoutOneIsRefusedNotDropped() {
        Console.ExternalReferral noAddress = new Console.ExternalReferral("PT2", "QC-777", "Jean", "Pelletier", null,
                "Cardiology", null, "Arrhythmia", Priority.ROUTINE, Desk.NOV_20);
        assertTrue(app.console.recordExternalReferral(noAddress).startsWith("External referral R1 recorded"));
        assertEquals(List.of("EP1|-"), app.rows("SELECT professional_code || '|' || COALESCE(practice_address, '-') "
                + "FROM healthcare_professionals WHERE is_external = 1"));

        Console.ExternalReferral withAddress = new Console.ExternalReferral("PT2", "QC-777", "Jean", "Pelletier",
                "12 Rue du Port, Longueuil", "Cardiology", null, "Syncope", Priority.HIGH, Desk.NOV_20);
        DomainException e = assertThrows(DomainException.class, () -> app.console.recordExternalReferral(withAddress));
        assertEquals("licence QC-777 is recorded without a practice address; the details of a recorded physician "
                + "are not changed here, so leave the address empty", e.getMessage());
        assertEquals(1, app.count("SELECT COUNT(*) FROM referrals"), "nothing was stored");
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'record external referral'"));
        assertEquals(List.of("EP1|-"), app.rows("SELECT professional_code || '|' || COALESCE(practice_address, '-') "
                + "FROM healthcare_professionals WHERE is_external = 1"));
        assertNull(app.console.findExternalPhysician("QC-777").getPracticeAddress());

        // the existing identity checks still apply, and the same referral without the address is recorded
        Console.ExternalReferral otherName = new Console.ExternalReferral("PT2", "QC-777", "Jeanne", "Pelletier", null,
                "Cardiology", null, "Syncope", Priority.HIGH, Desk.NOV_20);
        assertTrue(assertThrows(DomainException.class, () -> app.console.recordExternalReferral(otherName))
                .getMessage().startsWith("licence QC-777 is recorded for Jean Pelletier"));
        Console.ExternalReferral blankAddress = new Console.ExternalReferral("PT2", "QC-777", "Jean", "Pelletier", " ",
                "Cardiology", null, "Syncope", Priority.HIGH, Desk.NOV_20);
        assertTrue(app.console.recordExternalReferral(blankAddress).startsWith("External referral R2 recorded"));

        // after a restart the physician is still recorded without an address
        app = Desk.restart(app, "admin");
        assertNull(app.console.findExternalPhysician("QC-777").getPracticeAddress());
        assertEquals(2, app.console.getReferralsOf("PT2").size());
    }
}
