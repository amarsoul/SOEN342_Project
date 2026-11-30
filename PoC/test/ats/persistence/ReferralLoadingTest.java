package ats.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.HealthcareProfessional;
import ats.domain.Referral;
import ats.domain.Registries;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// ProfessionalMapper and DataLoader with external physicians: rows written by another program (or an
// earlier version) are loaded with is_external and practice_address, kept apart from the clinic
// professionals, and a referral issued by one keeps its identities. An external physician stored as a
// service provider is reported instead of being loaded as one.
class ReferralLoadingTest {

    @TempDir
    Path tmp;
    private Path file;

    @BeforeEach
    void importedDatabase() {
        file = tmp.resolve("ats.db");
        try (TestApp app = TestApp.start(file)) {
            app.importSample();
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
    void externalPhysicianAndItsReferralAreRestored() {
        exec("INSERT INTO healthcare_professionals(professional_code, licence_number, first_name, last_name, phone, "
                        + "profession, is_external, practice_address) VALUES ('EP7', 'QC-555', 'Jean', 'Pelletier', "
                        + "'450-555-0199', 'Physician', 1, '12 Rue du Port, Longueuil')",
                "INSERT INTO referrals(referral_number, patient_id, issued_by_professional_id, recorded_by_user_id, "
                        + "requested_specialty_id, clinical_reason, priority, status, date_issued) "
                        + "SELECT 'R4', p.id, h.id, u.id, s.id, 'Arrhythmia', 'ROUTINE', 'OPEN', '2026-11-12' "
                        + "FROM patients p, healthcare_professionals h, user_accounts u, medical_specialties s "
                        + "WHERE p.patient_code = 'PT3' AND h.professional_code = 'EP7' AND u.username = 'admin' "
                        + "AND s.name = 'Cardiology'");
        Registries reg = load();

        HealthcareProfessional ep = reg.professionals().findExternal("qc-555");
        assertTrue(ep.isExternal());
        assertEquals("12 Rue du Port, Longueuil", ep.getPracticeAddress());
        assertEquals("450-555-0199", ep.getPhone());
        assertNull(reg.professionals().find("EP7"), "not found among clinic professionals");
        assertFalse(reg.professionals().getAll().contains(ep));
        assertEquals(5, reg.professionals().getAll().size());
        Referral r = reg.referrals().find("R4");
        assertSame(ep, r.getIssuedBy());
        assertSame(reg.users().find("admin"), r.getRecordedBy());
        assertSame(r, reg.patients().find("PT3").findValidReferral(reg.specialties().find("Cardiology"), null));
        assertEquals("EP8", reg.professionals().newExternalPhysician("QC-9", "A", "B", null).getId(),
                "the external codes continue from the highest stored one");
        assertEquals("R5", reg.referrals().nextReferralNumber(0));
    }

    @Test
    void externalPhysicianStoredAsAServiceProviderIsReported() {
        exec("INSERT INTO healthcare_professionals(professional_code, licence_number, first_name, last_name, profession, "
                        + "is_external) VALUES ('EP1', 'QC-1', 'Jean', 'Pelletier', 'Physician', 1)",
                "INSERT INTO service_providers(service_type_id, professional_id) SELECT s.id, h.id FROM service_types s, "
                        + "healthcare_professionals h WHERE s.service_code = 'ST2' AND h.professional_code = 'EP1'");
        assertTrue(assertThrows(RuntimeException.class, this::load).getMessage()
                .contains("external physician Jean Pelletier does not provide clinic services"));
    }
}
