package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Priority;
import ats.domain.Repetition;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Shared set-up of the iCal export tests (synthetic data only). "Today" is Monday 2026-11-30, 09:05.
// PT1 carries distinctive synthetic "secret" values (name, RAMQ, phone, address, birth date) and so do
// its clinical data and the referrals' clinical reasons, so a test can prove none of them is exported.
//   A00001 PT1, ST1, HP1 Tremblay, S0009 2026-11-30 09:00-09:30: arrived, consultation, COMPLETED
//          (observations, diagnosis, recommendations, notes, a REQUESTED follow-up ST3 without a slot)
//   A00002 PT2, ST3, HP3 Gagnon,   S0015 2026-11-30 10:00-10:30: ARRIVED
//   A00003 PT1, ST2, HP2 Bouchard, S0011 2026-12-01 10:00-11:00: CONFIRMED with R1 (INTERNAL, by HP1)
//   A00004 PT2, ST2, HP2 Bouchard, S0016 2026-12-02 10:00-11:00: CONFIRMED with R2 (EXTERNAL, EP1 Bergeron)
//   A00005 PT3, ST1, HP1 Tremblay, S0018 2026-12-03 09:00-09:30: CONFIRMED, no referral
//   A00006 PT3, ST1, HP1 Tremblay, (S0019) 2026-12-03 09:30:       CANCELLED
// Free: S0017 (HP2 2026-12-02 11:00-12:00), S0019 (HP1 2026-12-03 09:30), S0020 and S0021 (HP3
// 2026-12-03 09:00 and 09:30). Accounts: admin, atremblay (HP1), sgagnon (HP3). Current user: admin.
final class Agenda {

    static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    static final LocalDate DEC_2 = LocalDate.of(2026, 12, 2);
    static final LocalDate DEC_3 = LocalDate.of(2026, 12, 3);
    static final LocalDate DEC_4 = LocalDate.of(2026, 12, 4);

    // every synthetic secret of the set-up: none may appear in any exported calendar
    static final List<String> SECRETS = List.of("PATIENT_SECRET_NAME", "PATIENT_SECRET_SURNAME", "RAMQ_SECRET_VALUE",
            "PHONE_SECRET_VALUE", "ADDRESS_SECRET_VALUE", "1901-02-03", "19010203", "OBSERVATION_SECRET_VALUE",
            "DIAGNOSIS_SECRET_VALUE", "J99.9", "TREATMENT_SECRET_VALUE", "FOLLOWUP_SECRET_VALUE",
            "ADDITIONAL_NOTES_SECRET_VALUE", "CLINICAL_REASON_SECRET_VALUE", "EXTERNAL_REASON_SECRET_VALUE",
            "COTO85061502", "GIRT92082403", "514-555", "PT1", "PT2", "PT3", "Olivier", "Cote", "Thomas", "Girard");

    private Agenda() {
    }

    static TestApp open(Path file) {
        TestApp app = Clinic.open(file);
        Clinic.prepare(app);
        availability(app, "HP2", DEC_2, LocalTime.of(10, 0), LocalTime.of(12, 0), 60);
        availability(app, "HP1", DEC_3, LocalTime.of(9, 0), LocalTime.of(10, 0), 30);
        availability(app, "HP3", DEC_3, LocalTime.of(9, 0), LocalTime.of(10, 0), 30);
        app.close();
        // PT1's synthetic secrets, written before the program loads them
        Clinic.exec(file, "UPDATE patients SET first_name = 'PATIENT_SECRET_NAME', last_name = 'PATIENT_SECRET_SURNAME', "
                + "insurance_number = 'RAMQ_SECRET_VALUE', phone = 'PHONE_SECRET_VALUE', address = 'ADDRESS_SECRET_VALUE', "
                + "date_of_birth = '1901-02-03' WHERE patient_code = 'PT1'");
        app = Clinic.open(file);

        Clinic.arrive(app, "PT1", "A00001");
        app.console.switchUser("atremblay");
        app.console.startConsultation("A00001");
        app.console.recordObservations("OBSERVATION_SECRET_VALUE");
        app.console.addDiagnosis("J99.9", "DIAGNOSIS_SECRET_VALUE");
        app.console.recordRecommendations("TREATMENT_SECRET_VALUE", "FOLLOWUP_SECRET_VALUE");
        app.console.requestFollowUp("ST3", "2026-12-01 to 2026-12-31");
        app.console.endConsultation("ADDITIONAL_NOTES_SECRET_VALUE");
        Desk.issue(app, "PT1", null, "HP2", "CLINICAL_REASON_SECRET_VALUE", Priority.HIGH);            // R1
        app.console.switchUser("admin");
        app.console.recordExternalReferral(new Console.ExternalReferral("PT2", "QC-12345", "Louise", "Bergeron",
                "200 Rue Principale, Laval", "Cardiology", null, "EXTERNAL_REASON_SECRET_VALUE", Priority.URGENT,
                LocalDate.of(2026, 11, 20)));                                                         // R2, EP1
        assertEquals("A00003", app.book("PT1", "ST2", DEC_1, DEC_1, "S0011"));
        assertEquals("A00004", app.book("PT2", "ST2", DEC_2, DEC_2, "S0016"));
        assertEquals("A00005", app.book("PT3", "ST1", DEC_3, DEC_3, "S0018"));
        assertEquals("A00006", app.book("PT3", "ST1", DEC_3, DEC_3, "S0019"));
        app.console.cancelAppointment("A00006");
        Clinic.arrive(app, "PT2", "A00002");

        assertEquals(List.of("A00001|COMPLETED|S0009|-", "A00002|ARRIVED|S0015|-", "-|REQUESTED|-|-",
                        "A00003|CONFIRMED|S0011|R1", "A00004|CONFIRMED|S0016|R2", "A00005|CONFIRMED|S0018|-",
                        "A00006|CANCELLED|-|-"),
                app.rows("SELECT COALESCE(a.appointment_number, '-') || '|' || a.status || '|' || COALESCE(t.slot_code, '-') "
                        + "|| '|' || COALESCE(r.referral_number, '-') FROM appointments a LEFT JOIN time_slots t "
                        + "ON t.id = a.time_slot_id LEFT JOIN referrals r ON r.id = a.referral_id ORDER BY a.id"));
        assertEquals(List.of("S0016|HP2", "S0017|HP2", "S0018|HP1", "S0019|HP1", "S0020|HP3", "S0021|HP3"),
                app.rows("SELECT t.slot_code || '|' || h.professional_code FROM time_slots t JOIN healthcare_professionals h "
                        + "ON h.id = t.professional_id WHERE t.id > 15 ORDER BY t.id"));
        return app;
    }

    private static void availability(TestApp app, String hp, LocalDate day, LocalTime start, LocalTime end, int minutes) {
        app.console.startAvailability(hp);
        app.console.specifyAvailability("Main Clinic", day, day, Repetition.DAILY, Set.of(), null, start, end, minutes);
        app.console.confirmAvailability();
    }

    static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // the appointment numbers of the events, in file order (from "DESCRIPTION:Appointment A0000n...")
    static List<String> numbers(Path file) {
        List<String> found = new ArrayList<>();
        Matcher m = Pattern.compile("DESCRIPTION:Appointment (A\\d{5})").matcher(read(file).replace("\r\n ", ""));
        while (m.find()) {
            found.add(m.group(1));
        }
        assertEquals(found.size(), count(read(file), "BEGIN:VEVENT"), "one description per event");
        return found;
    }

    static long count(String text, String line) {
        return text.replace("\r\n ", "").lines().filter(l -> l.equals(line)).count();
    }

    // no synthetic secret anywhere in the file (all properties, UIDs included)
    static void assertNoSecret(Path file) {
        String text = read(file).replace("\r\n ", "");
        for (String secret : SECRETS) {
            assertTrue(!text.contains(secret), secret + " must not be exported:\n" + text);
        }
    }
}
