package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import ats.domain.ServiceType;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Record External Referral: staff transcribe a referral issued by an external physician. The physician
// is stored with is_external = 1 and its practice address, is not a clinic professional, gets no account;
// the referral is issued by the physician and recorded by the staff account.
class ExternalReferralTest {

    private static final String PHYSICIANS = "SELECT professional_code || '|' || licence_number || '|' || first_name "
            + "|| ' ' || last_name || '|' || profession || '|' || is_external || '|' || COALESCE(practice_address, '-') "
            + "FROM healthcare_professionals WHERE is_external = 1 ORDER BY id";
    private static final String REFERRAL = "SELECT r.referral_number || '|' || p.patient_code || '|' "
            + "|| i.professional_code || '|' || u.username || '|' || COALESCE(s.name, '-') || '|' "
            + "|| COALESCE(q.professional_code, '-') || '|' || r.clinical_reason || '|' || r.priority || '|' || r.status "
            + "|| '|' || r.date_issued FROM referrals r JOIN patients p ON p.id = r.patient_id "
            + "JOIN healthcare_professionals i ON i.id = r.issued_by_professional_id "
            + "LEFT JOIN user_accounts u ON u.id = r.recorded_by_user_id "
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

    private Console.ExternalReferral form(String patient, String licence, String first, String last, String specialty,
                                          String professional, String reason, Priority priority, LocalDate issued) {
        return new Console.ExternalReferral(patient, licence, first, last, null, specialty, professional, reason,
                priority, issued);
    }

    @Test
    void administrativeStaffRecordAValidExternalReferral() {
        String m = app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null));
        assertTrue(m.startsWith("External referral R1 recorded (OPEN): R1  PT2 Olivier Cote -> Cardiology, priority URGENT"), m);
        assertEquals(List.of("EP1|QC-12345|Louise Bergeron|Physician|1|200 Rue Principale, Laval"), app.rows(PHYSICIANS));
        assertEquals(List.of("R1|PT2|EP1|admin|Cardiology|-|Palpitations and shortness of breath|URGENT|OPEN|2026-11-20"),
                app.rows(REFERRAL));
        assertEquals(List.of("record external referral|Referral|admin|PT2"), app.rows("SELECT l.action || '|' "
                + "|| l.record_type || '|' || u.username || '|' || p.patient_code FROM activity_log_entries l "
                + "JOIN user_accounts u ON u.id = l.performed_by_user_id JOIN patients p ON p.id = l.patient_id "
                + "WHERE l.action = 'record external referral'"));
        Referral r = app.reg().referrals().find("R1");
        assertSame(app.console.findExternalPhysician("qc-12345"), r.getIssuedBy());
        assertSame(app.console.getCurrentUser(), r.getRecordedBy());
    }

    @Test
    void professionalAccountCannotUseTheAdministrativeWorkflow() {
        app.console.switchUser("atremblay");
        String denied = "access denied: only administrative staff can record external referrals";
        assertEquals(denied, message(() -> app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null))));
        assertEquals(denied, message(() -> app.console.findExternalPhysician("QC-12345")));
        assertEquals(0, app.count("SELECT COUNT(*) FROM referrals"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM healthcare_professionals WHERE is_external = 1"));
    }

    @Test
    void externalPhysicianStaysExternalWithLicenceAndAddressAfterRestart() {
        app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null));
        app = Desk.restart(app, "admin");

        HealthcareProfessional ep = app.console.findExternalPhysician("QC-12345");
        assertTrue(ep.isExternal());
        assertEquals("EP1", ep.getId());
        assertEquals("QC-12345", ep.getLicenceNumber());
        assertEquals("200 Rue Principale, Laval", ep.getPracticeAddress());
        assertEquals("Louise Bergeron", ep.getFullName());
        assertFalse(ep.practisesAtClinic());
        assertTrue(ep.getSpecialties().isEmpty() && ep.getLocations().isEmpty() && ep.getTimeSlots().isEmpty());
        assertFalse(app.reg().professionals().getAll().contains(ep), "not a clinic professional");
        assertNull(app.reg().professionals().find("EP1"));
        for (ServiceType st : app.reg().serviceTypes().getAll()) {
            assertFalse(st.getProviders().contains(ep), "provides no clinic service");
        }
        Referral r = app.reg().referrals().find("R1");
        assertSame(ep, r.getIssuedBy());
        assertSame(app.reg().users().find("admin"), r.getRecordedBy());
        assertEquals(LocalDate.of(2026, 11, 20), r.getDateIssued());
        assertEquals(ReferralStatus.OPEN, r.getStatus());

        // a later referral from the same physician reuses the stored physician; the number continues
        String m = app.console.recordExternalReferral(form("PT3", "qc-12345", "", "", null, "HP2", "Syncope",
                Priority.HIGH, LocalDate.of(2026, 11, 25)));
        assertTrue(m.startsWith("External referral R2 recorded"), m);
        assertEquals(1, app.count("SELECT COUNT(*) FROM healthcare_professionals WHERE is_external = 1"));
        assertSame(ep, app.reg().referrals().find("R2").getIssuedBy());
    }

    @Test
    void referringAndRecordingIdentitiesStayDistinctAndNothingIsFabricated() {
        app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null));
        Referral r = app.reg().referrals().find("R1");
        assertTrue(r.getIssuedBy().isExternal());
        assertEquals("admin", r.getRecordedBy().getUsername());
        for (var u : app.reg().users().getAll()) {
            assertFalse(u.getPerson() == r.getIssuedBy(), "the external physician has no account");
        }
        assertEquals(List.of("admin", "atremblay", "mbouchard"), app.rows("SELECT username FROM user_accounts ORDER BY id"));
        assertEquals(5, app.count("SELECT COUNT(*) FROM healthcare_professionals WHERE is_external = 0"),
                "no clinic professional was created");
        assertEquals(0, app.count("SELECT COUNT(*) FROM professional_specialties ps JOIN healthcare_professionals h "
                + "ON h.id = ps.professional_id WHERE h.is_external = 1"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM professional_locations pl JOIN healthcare_professionals h "
                + "ON h.id = pl.professional_id WHERE h.is_external = 1"));

        // a CSV row with the external physician's name creates a clinic professional; the physician keeps no slot
        Path csv = TestApp.writeCsv(tmp, "bergeron.csv", "First Name,Last Name,Title,Specialty,Date,Start,End",
                "Louise,Bergeron,Dr.,Cardiology,2026-12-04,10:00,11:00");
        assertEquals(1, app.console.importAvailability(csv.toString()).imported());
        assertTrue(r.getIssuedBy().getTimeSlots().isEmpty());
        assertEquals("HP6", app.reg().professionals().findByName("Louise", "Bergeron").getId());
    }

    @Test
    void incompleteOrInconsistentReferralsAreRefusedWithTheReason() {
        LocalDate issued = Desk.NOV_20;
        assertEquals("no patient with id PT9", message(() -> app.console.recordExternalReferral(
                form("PT9", "QC-1", "Louise", "Bergeron", "Cardiology", null, "x", Priority.HIGH, issued))));
        assertEquals("the licence number of the referring physician is required", message(() -> app.console
                .recordExternalReferral(form("PT2", " ", "Louise", "Bergeron", "Cardiology", null, "x", Priority.HIGH, issued))));
        assertEquals("the first and last name of the referring physician are required (licence QC-1 is not recorded yet)",
                message(() -> app.console.recordExternalReferral(
                        form("PT2", "QC-1", "Louise", "", "Cardiology", null, "x", Priority.HIGH, issued))));
        assertEquals("the referral must request a specialty or a professional", message(() -> app.console
                .recordExternalReferral(form("PT2", "QC-1", "Louise", "Bergeron", "", "", "x", Priority.HIGH, issued))));
        assertEquals("no specialty Neurology", message(() -> app.console.recordExternalReferral(
                form("PT2", "QC-1", "Louise", "Bergeron", "Neurology", null, "x", Priority.HIGH, issued))));
        assertEquals("the clinical reason is required", message(() -> app.console.recordExternalReferral(
                form("PT2", "QC-1", "Louise", "Bergeron", "Cardiology", null, " ", Priority.HIGH, issued))));
        assertEquals("the priority is required (URGENT, HIGH or ROUTINE)", message(() -> app.console.recordExternalReferral(
                form("PT2", "QC-1", "Louise", "Bergeron", "Cardiology", null, "x", null, issued))));
        assertEquals("the date the referral was issued is required", message(() -> app.console.recordExternalReferral(
                form("PT2", "QC-1", "Louise", "Bergeron", "Cardiology", null, "x", Priority.HIGH, null))));
        assertEquals("the date issued 2026-12-01 is in the future", message(() -> app.console.recordExternalReferral(
                form("PT2", "QC-1", "Louise", "Bergeron", "Cardiology", null, "x", Priority.HIGH, Desk.DEC_1))));
        assertEquals(0, app.count("SELECT COUNT(*) FROM referrals"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM healthcare_professionals WHERE is_external = 1"));
        assertTrue(app.reg().professionals().getExternals().isEmpty());

        // a known licence with another name, or the licence of a clinic professional
        app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null));
        assertEquals("licence QC-12345 is recorded for Louise Bergeron; check the licence number or the name",
                message(() -> app.console.recordExternalReferral(
                        form("PT3", "QC-12345", "Paul", "Bergeron", "Cardiology", null, "x", Priority.HIGH, issued))));
        Clinic.exec(file, "UPDATE healthcare_professionals SET licence_number = 'QC-777' WHERE professional_code = 'HP1'");
        app = Desk.restart(app, "admin");
        assertEquals("licence QC-777 belongs to clinic professional HP1 Am\u00e9lie Tremblay; a clinic professional issues "
                + "referrals through Issue Referral", message(() -> app.console.recordExternalReferral(
                form("PT3", "QC-777", "Amelie", "Tremblay", "Cardiology", null, "x", Priority.HIGH, issued))));
        assertEquals(1, app.count("SELECT COUNT(*) FROM referrals"));
    }

    @Test
    void failedSaveLeavesNeitherReferralNorPhysician() {
        Clinic.failOn(file, "BEFORE INSERT ON referrals");
        assertThrows(PersistenceException.class,
                () -> app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null)));
        assertEquals(0, app.count("SELECT COUNT(*) FROM healthcare_professionals WHERE is_external = 1"),
                "the physician saved in the same transaction is rolled back");
        assertEquals(0, app.count("SELECT COUNT(*) FROM referrals"));
        assertTrue(app.reg().professionals().getExternals().isEmpty());
        assertNull(app.console.findExternalPhysician("QC-12345"));

        Clinic.dropTrigger(file);
        assertTrue(app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null))
                .startsWith("External referral R1 recorded"));
        assertEquals("EP1", app.console.findExternalPhysician("QC-12345").getId());
    }
}
