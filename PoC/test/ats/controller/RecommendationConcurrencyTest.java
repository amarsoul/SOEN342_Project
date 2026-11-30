package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import ats.TestApp;
import ats.domain.Consultation;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO10 with two programs (two Database connections, two Consoles) on one database file: a field left
// blank keeps the value stored in the database, never a stale value from the program's memory.
class RecommendationConcurrencyTest {

    private static final String TREATMENT = "Rest and fluids";
    private static final String FOLLOW_UP = "Review in two weeks";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp a;
    private TestApp b;

    @BeforeEach
    void bothSessionsOpenTheConsultation() {
        file = tmp.resolve("ats.db");
        a = Clinic.arrivedAndWithTremblay(file);
        a.console.startConsultation("A00001");
        b = Clinic.open(file);
        b.console.switchUser("atremblay");
        b.console.startConsultation("A00001");   // resumes the stored consultation, before any CO10
        assertEquals(1, b.count("SELECT COUNT(*) FROM consultations"));
    }

    @AfterEach
    void stop() {
        if (b != null) {
            b.close();
        }
        if (a != null) {
            a.close();
        }
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    @Test
    void treatmentThenFollowUpFromAnotherSessionKeepsBoth() {
        a.console.recordRecommendations(TREATMENT, "");
        b.console.recordRecommendations("", FOLLOW_UP);
        assertBothSaved(b);
    }

    @Test
    void followUpThenTreatmentFromAnotherSessionKeepsBoth() {
        a.console.recordRecommendations(null, FOLLOW_UP);
        b.console.recordRecommendations(TREATMENT, " ");
        assertBothSaved(b);
    }

    // B's memory holds an older treatment than the database: leaving it blank must not bring it back
    @Test
    void blankFieldNeverRestoresAnOlderValueFromMemory() {
        a.console.recordRecommendations("Rest", "");
        b.console.recordRecommendations("", "Review in a month");   // B now holds "Rest" in memory
        a.console.recordRecommendations(TREATMENT, "");             // A replaces it in the database
        b.console.recordRecommendations("", FOLLOW_UP);
        assertBothSaved(b);
    }

    // the database row, the memory of the session that saved last, and a restart
    private void assertBothSaved(TestApp last) {
        assertEquals(TREATMENT + "|" + FOLLOW_UP, stored());

        Consultation c = last.console.getCurrentConsultation();
        assertSame(last.reg().appointments().find("A00001").getConsultation(), c);
        assertEquals(TREATMENT, c.getTreatmentRecommendations());
        assertEquals(FOLLOW_UP, c.getFollowUpRequirements());

        b.close();
        a.close();
        b = null;
        a = Clinic.open(file);
        a.console.switchUser("atremblay");
        a.console.startConsultation("A00001");
        Consultation restored = a.console.getCurrentConsultation();
        assertEquals(TREATMENT, restored.getTreatmentRecommendations());
        assertEquals(FOLLOW_UP, restored.getFollowUpRequirements());
        assertEquals(TREATMENT + "|" + FOLLOW_UP, stored());
    }

    private String stored() {
        return TestApp.rows(file, "SELECT COALESCE(treatment_recommendations, '-') || '|' "
                + "|| COALESCE(follow_up_requirements, '-') FROM consultations").get(0);
    }
}
