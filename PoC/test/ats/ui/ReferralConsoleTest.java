package ats.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.SystemDate;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Phase 3b end-to-end: the real program (Menu.launch) with scripted keyboard input on a temporary
// database, over four runs: import and accounts; a professional issues a referral and requests a
// follow-up; staff book Cardiology with that referral, record an external referral and confirm the
// pending follow-up; after a restart everything is still linked.
class ReferralConsoleTest {

    @TempDir
    Path dir;
    private Path db;
    private InputStream originalIn;
    private PrintStream originalOut;

    private record Run(int status, String out) {
        int at(String text) {
            int i = out.indexOf(text);
            assertTrue(i >= 0, "output should contain \"" + text + "\":\n" + out);
            return i;
        }
    }

    @BeforeEach
    void keep() {
        db = dir.resolve("referrals.db");
        originalIn = System.in;
        originalOut = System.out;
        SystemDate.setTime(LocalTime.of(9, 5));
    }

    @AfterEach
    void restore() {
        System.setIn(originalIn);
        System.setOut(originalOut);
        SystemDate.setTime(null);
    }

    private Run run(List<String> input, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setIn(new ByteArrayInputStream((String.join("\n", input) + "\n").getBytes(StandardCharsets.UTF_8)));
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            return new Run(Menu.launch(args), out.toString(StandardCharsets.UTF_8));
        } finally {
            System.setOut(originalOut);
            System.setIn(originalIn);
        }
    }

    @Test
    void issueBookRecordConfirmAndRestart() {
        // 1-2. admin: import, the professional's account, a booking and the arrival for today's consultation
        Run first = run(List.of(
                "1", TestApp.SAMPLE_CSV.toString(),
                "7", "HP1", "atremblay",
                "5", "Lavoie", "ST1", "2026-11-30", "2026-11-30", "S0009", "y",
                "6", "Lavoie", "A00001",
                "11", "Lavoie",
                "0"), "--today", "2026-11-30", "--db", db.toString());
        assertEquals(0, first.status());
        first.at("14 slots imported");
        first.at("12. Record an external referral");
        first.at("13. Confirm or reject a pending appointment request");
        first.at("Error: access denied: only a healthcare professional practising at the clinic can issue referrals");

        // 3-4. the professional issues a referral (a missing detail first, then corrected) and, during the
        // consultation, requests a follow-up
        Run second = run(List.of(
                "11", "Cote",
                "4",
                "1", "Cardiology",
                "3", "Chest pain on exertion", "high",
                "4",
                "8", "A00001",
                "1", "Cough, no fever", ".",
                "4", "ST3", "2026-12-01", "2026-12-31",
                "5", "",
                "0"), "--today", "2026-11-30", "--db", db.toString(), "--user", "atremblay");
        assertEquals(0, second.status());
        second.at("11. Issue a referral (UC3)");
        second.at("Referral for PT2  Olivier Cote");
        second.at("Error: the referral is incomplete: a requested specialty or professional, the clinical reason, "
                + "the priority missing");
        second.at("Professionals practising it at the clinic:\n  HP2  Dr. Marc Bouchard, Cardiology");
        second.at("Referral R1 issued (OPEN): R1  PT2 Olivier Cote -> Cardiology, priority HIGH");
        second.at("Follow-up requested: Primary care assessment, 2026-12-01 to 2026-12-31, status REQUESTED");
        second.at("Consultation completed; appointment A00001 is COMPLETED.");

        // 5-10. admin: book Cardiology with R1, see the link, record an external referral, confirm the follow-up
        Run third = run(List.of(
                "5", "Cote", "ST2", "2026-12-01", "2026-12-01", "S0011", "y",
                "14", "Cote",
                "12", "Girard", "QC-12345", "Louise", "Bergeron", "200 Rue Principale, Laval",
                "Cardiology", "", "Palpitations", "URGENT", "2026-11-20",
                "13", "1", "C", "S0012", "y",
                "0"), "--today", "2026-11-30", "--db", db.toString());
        assertEquals(0, third.status());
        third.at("Referral: R1, priority HIGH, from Am");
        third.at("Appointment confirmed. Number: A00002");
        third.at("R1  PT2 Olivier Cote -> Cardiology, priority HIGH, referred by Am");
        assertFalse(third.out().contains("Chest pain"), "staff do not see the clinical reason of R1");
        third.at("SCHEDULED\n      used by appointment A00002 (2026-12-01, CONFIRMED)");
        third.at("External referral R2 recorded (OPEN): R2  PT3 Thomas Girard -> Cardiology, priority URGENT, "
                + "reason: Palpitations, referred by external physician Louise Bergeron, recorded by admin, issued 2026-11-20, OPEN");
        third.at("1. PT1 Emilie Lavoie, ST3 Primary care assessment, preferred 2026-12-01 to 2026-12-31, "
                + "follow-up of appointment A00001");
        third.at("Preferred time frame: 2026-12-01 to 2026-12-31");
        third.at("S0012");
        third.at("Appointment A00003 confirmed.");

        // 11. restart: the statuses and links are stored
        Run fourth = run(List.of("14", "Girard", "13", "0"), "--today", "2026-11-30", "--db", db.toString());
        assertEquals(0, fourth.status());
        fourth.at("Database " + db + " loaded.");
        fourth.at("R2  PT3 Thomas Girard -> Cardiology, priority URGENT, referred by external "
                + "physician Louise Bergeron, recorded by admin, issued 2026-11-20, OPEN");
        assertFalse(fourth.out().contains("Palpitations"), "the listing does not show the clinical reason");
        fourth.at("No pending appointment requests.");

        assertEquals(List.of("A00001|PT1|-|COMPLETED|-", "A00002|PT2|R1|CONFIRMED|-", "A00003|PT1|-|CONFIRMED|A00001"),
                TestApp.rows(db, "SELECT a.appointment_number || '|' || p.patient_code || '|' "
                        + "|| COALESCE(r.referral_number, '-') || '|' || a.status || '|' || COALESCE(c.appointment_number, '-') "
                        + "FROM appointments a JOIN patients p ON p.id = a.patient_id "
                        + "LEFT JOIN referrals r ON r.id = a.referral_id "
                        + "LEFT JOIN consultations k ON k.id = a.follow_up_of_consultation_id "
                        + "LEFT JOIN appointments c ON c.id = k.appointment_id ORDER BY a.appointment_number"));
        assertEquals(List.of("R1|SCHEDULED|HP1|-", "R2|OPEN|EP1|admin"), TestApp.rows(db, "SELECT r.referral_number "
                + "|| '|' || r.status || '|' || h.professional_code || '|' || COALESCE(u.username, '-') FROM referrals r "
                + "JOIN healthcare_professionals h ON h.id = r.issued_by_professional_id "
                + "LEFT JOIN user_accounts u ON u.id = r.recorded_by_user_id ORDER BY r.id"));
        assertEquals(List.of("EP1|QC-12345|1|200 Rue Principale, Laval"), TestApp.rows(db, "SELECT professional_code "
                + "|| '|' || licence_number || '|' || is_external || '|' || practice_address FROM healthcare_professionals "
                + "WHERE is_external = 1"));
        assertEquals(0, TestApp.count(db, "SELECT COUNT(*) FROM pragma_foreign_key_check"));
        assertEquals("ok", TestApp.rows(db, "PRAGMA integrity_check").get(0));
    }
}
