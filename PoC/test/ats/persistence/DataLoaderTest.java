package ats.persistence;

import static ats.TestApp.NOV_30;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.ActivityLogEntry;
import ats.domain.Appointment;
import ats.domain.Availability;
import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import ats.domain.Registries;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// B. DataLoader: registries, object identity, bidirectional links, derived state, counters.
class DataLoaderTest {

    @TempDir
    Path tmp;

    private Path prepared() {
        Path file = tmp.resolve("ats.db");
        try (TestApp app = TestApp.start(file)) {
            app.importSample();
            app.weekly("HP1", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 9),
                    Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), "09:00", "10:00", 30);   // S0015-S0018
            app.book("PT1", "ST1", NOV_30, NOV_30, "S0009");
        }
        return file;
    }

    @Test
    void everyRowIsOneObjectAndEveryLinkIsRebuilt() {
        Path file = prepared();
        try (Database db = Database.openFile(file)) {
            Registries reg = new DataLoader(db).load();

            // registries
            assertEquals(1, reg.locations().getAll().size());
            assertEquals(5, reg.specialties().getAll().size());
            assertEquals(3, reg.patients().getAll().size());
            assertEquals(5, reg.professionals().getAll().size());
            assertEquals(1, reg.users().getAll().size());
            assertEquals(3, reg.serviceTypes().getAll().size());
            assertEquals(18, reg.timeSlots().getAll().size());
            assertEquals(1, reg.appointments().getAll().size());
            assertTrue(reg.activityLog().getAll().isEmpty(), "the log is loaded lazily");

            // identity: one object per row, shared by every reference
            IdentityHashMap<HealthcareProfessional, Boolean> distinct = new IdentityHashMap<>();
            for (TimeSlot ts : reg.timeSlots().getAll()) {
                HealthcareProfessional hp = ts.getProfessional();
                assertSame(reg.professionals().find(hp.getId()), hp);
                assertTrue(hp.getTimeSlots().contains(ts), "professional -> slot");
                assertSame(reg.locations().find("Main Clinic"), ts.getLocation());
                distinct.put(hp, true);
            }
            assertEquals(5, distinct.size());
            HealthcareProfessional hp1 = reg.professionals().find("HP1");
            MedicalSpecialty fm = reg.specialties().find("Family Medicine");
            ServiceType st1 = reg.serviceTypes().find("ST1");
            assertSame(fm, hp1.getMainSpecialty());
            assertSame(fm, st1.getSpecialty());
            assertEquals(List.of(hp1), st1.getProviders());
            assertTrue(hp1.provides(st1));
            assertTrue(hp1.practisesAt(reg.locations().find("Main Clinic")));
            assertEquals(0, reg.serviceTypes().find("ST2").getRequirements().size());

            // availability <-> slots
            Availability av = hp1.getAvailabilities().get(0);
            List<TimeSlot> generated = hp1.getTimeSlots().stream().filter(ts -> ts.getAvailability() == av).toList();
            assertEquals(List.of("S0015", "S0016", "S0017", "S0018"), generated.stream().map(TimeSlot::getId).toList());
            assertEquals(Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), av.getDaysOfWeek());
            assertTrue(reg.timeSlots().find("S0009").getAvailability() == null, "imported slots have no availability");

            // appointment <-> slot, derived occupancy
            Appointment a = reg.appointments().getAll().get(0);
            TimeSlot s9 = reg.timeSlots().find("S0009");
            assertSame(s9, a.getTimeSlot());
            assertSame(a, s9.getOccupant());
            assertFalse(s9.isAvailable());
            assertTrue(reg.timeSlots().find("S0010").isAvailable());
            assertSame(reg.patients().find("PT1"), a.getPatient());
            assertSame(reg.users().find("admin"), a.getBookedBy());

            // counters follow the stored codes without using any
            assertEquals("A00002", reg.appointments().peekNextAppointmentNumber());
            assertEquals("S0019", reg.timeSlots().peekNextId());
            assertEquals("HP6", reg.professionals().newProfessional("New", "Person", "Dr.").getId());
            assertEquals("PT4", reg.patients().add("New", "Patient", null, null, null).getPatientId());

            // a second load gives new objects (a new identity map), never mixed with the first
            Registries again = new DataLoader(db).load();
            assertNotSame(hp1, again.professionals().find("HP1"));
            assertEquals(hp1.getDbId(), again.professionals().find("HP1").getDbId());
        }
    }

    @Test
    void storedActivityLogCanBeRead() {
        Path file = prepared();
        try (Database db = Database.openFile(file)) {
            DataLoader loader = new DataLoader(db);
            Registries reg = loader.load();
            List<ActivityLogEntry> log = loader.loadActivityLog(reg);
            assertEquals(List.of("import availability", "make availability", "book appointment"),
                    log.stream().map(ActivityLogEntry::action).toList());
            ActivityLogEntry booking = log.get(log.size() - 1);
            assertSame(reg.patients().find("PT1"), booking.concerns());
            assertSame(reg.users().find("admin"), booking.performedBy());
            assertEquals(TestApp.TODAY, booking.timestamp().toLocalDate());
        }
    }

    @Test
    void inconsistentDataIsDetected() throws SQLException {
        Path file = prepared();
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = raw.createStatement()) {
            s.execute("PRAGMA foreign_keys = OFF");   // simulate a database damaged by another tool
            s.execute("INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                    + "VALUES ('S0900', 999, 1, '2027-01-04', '09:00', '09:30')");
        }
        try (Database db = Database.openFile(file)) {
            PersistenceException e = assertThrows(PersistenceException.class, () -> new DataLoader(db).load());
            assertTrue(e.getMessage().startsWith("inconsistent database"), e.getMessage());
        }
    }
}
