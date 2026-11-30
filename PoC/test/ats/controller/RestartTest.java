package ats.controller;

import static ats.TestApp.NOV_30;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.HealthcareProfessional;
import ats.domain.Patient;
import ats.domain.Registries;
import ats.domain.TimeSlot;
import ats.persistence.Seeder;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// G. The restart test: the real start-up path (schema, seed, DataLoader, Console) on a temporary
// database file, closed and opened again. Also the identifier-continuity test of Part 4.
class RestartTest {

    @TempDir
    Path tmp;

    @Test
    void dataAndIdentifiersSurviveRestarts() {
        Path file = tmp.resolve("restart").resolve("ats.db");
        String first;
        try (TestApp app = TestApp.start(file)) {
            assertEquals(Seeder.Outcome.NEW_DATABASE_SEEDED, app.outcome);
            assertEquals(14, app.importSample().imported());
            assertEquals(8, app.weekly("HP1", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 18),
                    Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), "09:00", "10:00", 30));   // S0015-S0022
            first = app.book("PT1", "ST1", NOV_30, NOV_30, "S0009");
            assertEquals("A00001", first);
            TimeSlot s9 = app.reg().timeSlots().find("S0009");
            assertFalse(s9.isAvailable());
            assertEquals(first, s9.getOccupant().getAppointmentNumber());
        }

        try (TestApp app = TestApp.start(file)) {
            assertEquals(Seeder.Outcome.EXISTING_DATABASE, app.outcome, "the seed must not run again");
            Registries reg = app.reg();
            assertEquals(3, reg.patients().getAll().size());
            assertEquals(3, reg.serviceTypes().getAll().size());
            assertEquals(5, reg.professionals().getAll().size());
            assertEquals(22, reg.timeSlots().getAll().size());
            assertEquals(1, reg.professionals().find("HP1").getAvailabilities().size());

            // the original appointment, with the same number and the same objects
            List<Appointment> confirmed = reg.appointments().getConfirmed();
            assertEquals(1, confirmed.size());
            Appointment a = confirmed.get(0);
            assertEquals(first, a.getAppointmentNumber());
            assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
            TimeSlot s9 = reg.timeSlots().find("S0009");
            HealthcareProfessional hp1 = reg.professionals().find("HP1");
            Patient pt1 = reg.patients().find("PT1");
            assertSame(s9, a.getTimeSlot());
            assertSame(a, s9.getOccupant());
            assertFalse(s9.isAvailable(), "the slot stays occupied after a restart");
            assertSame(hp1, a.getProfessional());
            assertSame(hp1, s9.getProfessional());
            assertTrue(hp1.getTimeSlots().contains(s9));
            assertSame(pt1, a.getPatient());
            assertSame(reg.users().find("admin"), a.getBookedBy());
            assertSame(reg.serviceTypes().find("ST1"), a.getServiceType());
            assertEquals(LocalDate.of(2026, 11, 30), a.getDate());
            assertEquals("09:30", a.getEndTime().toString());

            // a booked slot is no longer proposed
            assertFalse(app.console.searchAvailability(new ats.domain.AvailabilityCriteria(reg.serviceTypes().find("ST1"),
                    null, null), NOV_30, NOV_30).contains(s9));

            // identifiers continue: next appointment A00002, next slot S0023
            assertEquals("A00002", app.book("PT2", "ST1", NOV_30, NOV_30, "S0010"));
            assertEquals(1, app.weekly("HP1", LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 21),
                    Set.of(DayOfWeek.MONDAY), "09:00", "09:30", 30));
            assertNotNull(reg.timeSlots().find("S0023"));
        }

        try (TestApp app = TestApp.start(file)) {
            Registries reg = app.reg();
            assertEquals(2, reg.appointments().getConfirmed().size());
            assertEquals(23, reg.timeSlots().getAll().size());
            assertEquals(3, reg.patients().getAll().size(), "no duplicated seed");
            assertEquals(1, app.count("SELECT COUNT(*) FROM user_accounts"));
            Set<String> codes = new HashSet<>();
            reg.timeSlots().getAll().forEach(ts -> codes.add(ts.getId()));
            assertEquals(23, codes.size(), "no duplicated slot id");
            assertEquals(List.of("A00001|S0009", "A00002|S0010"), app.rows("SELECT a.appointment_number, t.slot_code "
                    + "FROM appointments a JOIN time_slots t ON t.id = a.time_slot_id ORDER BY a.id"));
            assertEquals("A00003", app.book("PT3", "ST1", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 7), "S0015"));
        }
        TestApp.assertIntegrity(file);
        assertEquals(23, TestApp.count(file, "SELECT COUNT(*) FROM time_slots"));
        assertEquals(3, TestApp.count(file, "SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void countersFollowTheHighestStoredNumberNumerically() {
        Path file = tmp.resolve("counters.db");
        try (TestApp app = TestApp.start(file)) {
            app.importSample();
        }
        // another program stored S0100 and then S0099: the next id must come from the highest NUMBER
        try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file); var s = c.createStatement()) {
            s.execute("INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                    + "SELECT 'S0100', id, 1, '2027-01-04', '09:00', '09:30' FROM healthcare_professionals WHERE professional_code = 'HP1'");
            s.execute("INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                    + "SELECT 'S0099', id, 1, '2027-01-05', '09:00', '09:30' FROM healthcare_professionals WHERE professional_code = 'HP1'");
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
        try (TestApp app = TestApp.start(file)) {
            assertEquals(1, app.weekly("HP2", LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 4),
                    Set.of(DayOfWeek.MONDAY), "08:00", "08:30", 30));
            assertNotNull(app.reg().timeSlots().find("S0101"), "next id after S0100 is S0101");
            assertEquals("A00001", app.book("PT1", "ST1", NOV_30, NOV_30, "S0009"));
        }
    }
}
