package ats.controller;

import static ats.controller.Ward.message;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Resource;
import ats.domain.ResourceType;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// CO35 addResource and CO36 defineResourceRequirement (Clinic Administrator only, no log entry in the
// contracts), and their effect on CO21: the requirement limits the bookable slots, the allocation is
// stored with the booking and released by a cancellation, and (D-09) a requirement cannot be raised so
// that appointments already booked at overlapping times would need more than the resource's quantity.
// ST1 = Family medicine consultation (30 min), ST3 = Primary care assessment (30 min), both on 2026-12-02:
// S0015 Dr. Martin 09:00, S0017 Dr. Tremblay 09:00, S0018 Dr. Tremblay 09:30, S0019 Sophie Gagnon 09:00.
class ResourceManagementTest {

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Ward.open(file);
        app.console.switchUser("cadmin");
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        Clinic.assertClinicalIntegrity(file);
    }

    private List<String> requirements() {
        return app.rows("SELECT s.service_code || '|' || r.name || '|' || rr.quantity_needed FROM resource_requirements rr "
                + "JOIN service_types s ON s.id = rr.service_type_id JOIN resources r ON r.id = rr.resource_id "
                + "ORDER BY s.id, r.id");
    }

    // the ST1 slots proposed on 2026-12-02 (the search refuses an empty result)
    private List<String> st1Slots() {
        try {
            return searchSt1();
        } catch (ats.domain.DomainException e) {
            assertEquals("no slots available", e.getMessage());
            return List.of();
        }
    }

    private List<String> searchSt1() {
        return app.console.searchAvailability(new ats.domain.AvailabilityCriteria(app.reg().serviceTypes().find("ST1"),
                null, null), Ward.DEC_2, Ward.DEC_2).stream().map(TimeSlot::getId).sorted().toList();
    }

    private void room(int quantity, int st1Needs) {
        app.console.addResource("Exam room", ResourceType.ROOM, quantity, "Main Clinic");
        app.console.defineResourceRequirement("ST1", "Exam room", st1Needs);
        app.console.switchUser("admin");
    }

    @Test
    void theClinicAdministratorAddsRoomsEquipmentAndHumanRoles() {
        Resource room = app.console.addResource("  Exam room 1 ", ResourceType.ROOM, 3, "Main Clinic");
        app.console.addResource("ECG machine", ResourceType.EQUIPMENT, 1, "Main Clinic");
        app.console.addResource("Nurse", ResourceType.HUMAN_ROLE, 2, null);
        assertEquals("Exam room 1", room.getName());
        assertEquals(List.of("Exam room 1|ROOM|3|Main Clinic", "ECG machine|EQUIPMENT|1|Main Clinic", "Nurse|HUMAN_ROLE|2|-"),
                app.rows("SELECT r.name || '|' || r.type || '|' || r.quantity || '|' || COALESCE(l.name, '-') "
                        + "FROM resources r LEFT JOIN clinic_locations l ON l.id = r.location_id ORDER BY r.id"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE record_type = 'Resource'"),
                "CO35 has no log entry");
        app = Ward.restart(app, "admin");
        assertEquals(List.of("Exam room 1", "ECG machine", "Nurse"),
                app.console.getResources().stream().map(Resource::getName).toList(), "staff may view them");
        assertNull(app.reg().resources().find("Nurse").getLocation());
    }

    @Test
    void onlyTheClinicAdministratorManagesResources() {
        app.console.addResource("Exam room", ResourceType.ROOM, 1, "Main Clinic");
        for (String user : List.of("admin", "atremblay")) {
            app.console.switchUser(user);
            assertEquals("access denied: only a clinic administrator can add resources",
                    message(() -> app.console.addResource("Cast saw", ResourceType.EQUIPMENT, 1, "Main Clinic")));
            assertEquals("access denied: only a clinic administrator can define resource requirements",
                    message(() -> app.console.defineResourceRequirement("ST1", "Exam room", 1)));
        }
        assertEquals("access denied: only administrative staff can view resources",
                message(() -> app.console.getResources()));
        assertEquals(1, app.count("SELECT COUNT(*) FROM resources"));
        assertEquals(List.of(), requirements());
        assertEquals("ADMINISTRATIVE_STAFF", app.rows("SELECT role FROM user_accounts WHERE username = 'admin'").get(0),
                "the seeded admin account did not silently become a clinic administrator");
    }

    @Test
    void invalidOrDuplicateResourcesAreRefused() {
        app.console.addResource("Exam room", ResourceType.ROOM, 1, "Main Clinic");
        assertEquals("a resource named Exam room already exists",
                message(() -> app.console.addResource("EXAM ROOM", ResourceType.ROOM, 2, "Main Clinic")));
        assertEquals("the resource name is required", message(() -> app.console.addResource("  ", ResourceType.ROOM, 1, null)));
        assertEquals("the quantity must be at least 1",
                message(() -> app.console.addResource("Bed", ResourceType.EQUIPMENT, 0, "Main Clinic")));
        assertEquals("the quantity must be at least 1",
                message(() -> app.console.addResource("Bed", ResourceType.EQUIPMENT, -2, "Main Clinic")));
        assertEquals("the type is required (ROOM, EQUIPMENT or HUMAN_ROLE)",
                message(() -> app.console.addResource("Bed", null, 1, "Main Clinic")));
        assertEquals("no clinic location North Wing",
                message(() -> app.console.addResource("Bed", ResourceType.EQUIPMENT, 1, "North Wing")));
        assertEquals("a human role is not tied to a clinic location; leave the location empty",
                message(() -> app.console.addResource("Nurse", ResourceType.HUMAN_ROLE, 1, "Main Clinic")));

        // a duplicate added by another program meanwhile (this program's memory does not know it)
        try (TestApp other = Clinic.open(file)) {
            other.console.switchUser("cadmin");
            other.console.addResource("Bed", ResourceType.EQUIPMENT, 1, "Main Clinic");
        }
        assertEquals("a resource named bed was added in another session",
                message(() -> app.console.addResource("bed", ResourceType.EQUIPMENT, 1, "Main Clinic")));
        assertEquals(List.of("Exam room", "Bed"), app.rows("SELECT name FROM resources ORDER BY id"));
    }

    @Test
    void aRequirementIsAddedUpdatedValidatedAndRestored() {
        app.console.addResource("Exam room", ResourceType.ROOM, 2, "Main Clinic");
        assertEquals("ST1 Family medicine consultation now needs 1 x Exam room (new requirement).",
                app.console.defineResourceRequirement("ST1", "Exam room", 1));
        assertEquals("ST1 Family medicine consultation now needs 2 x Exam room (was 1).",
                app.console.defineResourceRequirement("ST1", "exam room", 2));
        assertEquals(List.of("ST1|Exam room|2"), requirements(), "updated, not duplicated");

        assertEquals("the quantity needed (3) is more than the 2 Exam room the clinic has",
                message(() -> app.console.defineResourceRequirement("ST1", "Exam room", 3)));
        assertEquals("the quantity needed must be at least 1",
                message(() -> app.console.defineResourceRequirement("ST1", "Exam room", 0)));
        assertEquals("no service type with id ST9", message(() -> app.console.defineResourceRequirement("ST9", "Exam room", 1)));
        assertEquals("no resource named Bed", message(() -> app.console.defineResourceRequirement("ST1", "Bed", 1)));
        assertEquals(List.of("ST1|Exam room|2"), requirements());
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE record_type IN ('Resource', "
                + "'ServiceType', 'ResourceRequirement')"), "CO36 has no log entry");

        app = Ward.restart(app, "admin");
        ServiceType st1 = app.reg().serviceTypes().find("ST1");
        assertEquals(2, st1.getQuantityNeeded(app.reg().resources().find("Exam room")));
        assertEquals(1, st1.getRequirements().size());
    }

    @Test
    void capacityLimitsTheSearchIsStoredWithTheBookingAndIsReleasedByACancellation() {
        room(1, 1);
        assertEquals(List.of("S0015", "S0017", "S0018"), st1Slots());
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.MARTIN_0900));
        assertEquals(List.of("S0018"), st1Slots(), "the only room is used 09:00-09:30; 09:30 is back-to-back, free");
        assertEquals(List.of("A00001|Exam room"), app.rows("SELECT a.appointment_number || '|' || r.name "
                + "FROM appointment_resources ar JOIN appointments a ON a.id = ar.appointment_id "
                + "JOIN resources r ON r.id = ar.resource_id"));
        assertEquals("A00002", Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930));

        app = Ward.restart(app, "admin");
        assertTrue(st1Slots().isEmpty(), "S0017 overlaps A00001's room after the restart too");
        app.console.cancelAppointment("A00001");
        assertEquals(List.of("S0015", "S0017"), st1Slots(), "the cancellation released the room");
        assertEquals(2, app.count("SELECT COUNT(*) FROM appointment_resources"), "the cancelled booking's row is history");
        assertEquals("A00003", Ward.book(app, "PT3", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900));
        app = Ward.restart(app, "admin");
        assertEquals(List.of(), st1Slots(), "A00003 holds the room at 09:00, A00002 at 09:30");
    }

    @Test
    void anIncreaseThatWouldOverloadBookedAppointmentsIsRefused() {
        // the contract's example: quantity 2, ST1 needs 1, two overlapping bookings; needing 2 would use 4
        room(2, 1);
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.MARTIN_0900);
        Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        app.console.switchUser("cadmin");
        assertEquals("Family medicine consultation cannot need 2 Exam room: appointments already booked at the same time "
                + "would need more than the 2 available. The requirement is unchanged (1).",
                message(() -> app.console.defineResourceRequirement("ST1", "Exam room", 2)));
        assertEquals(List.of("ST1|Exam room|1"), requirements());
        assertEquals(1, app.reg().serviceTypes().find("ST1").getQuantityNeeded(app.reg().resources().find("Exam room")));

        // another service's bookings count too: A00002 is replaced by an ST3 booking that also needs a room
        app.console.defineResourceRequirement("ST3", "Exam room", 1);
        app.console.switchUser("admin");
        app.console.cancelAppointment("A00002");
        assertEquals("A00003", Ward.book(app, "PT3", "ST3", Ward.DEC_2, Ward.GAGNON_0900));
        app.console.switchUser("cadmin");
        assertTrue(message(() -> app.console.defineResourceRequirement("ST1", "Exam room", 2))
                .startsWith("Family medicine consultation cannot need 2 Exam room"), "2 for A00001 + 1 for A00003 > 2");
        assertEquals(List.of("ST1|Exam room|1", "ST3|Exam room|1"), requirements());
    }

    @Test
    void legitimateIncreasesAreAllowed() {
        room(2, 1);
        // back-to-back (09:00-09:30 and 09:30-10:00) do not overlap: each interval would use 2 of 2
        Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.TREMBLAY_0900);
        Ward.book(app, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930);
        app.console.switchUser("cadmin");
        app.console.defineResourceRequirement("ST1", "Exam room", 2);
        assertEquals(List.of("ST1|Exam room|2"), requirements());

        // a cancelled overlapping booking is not counted
        app.console.defineResourceRequirement("ST1", "Exam room", 1);
        app.console.switchUser("admin");
        Ward.book(app, "PT3", "ST1", Ward.DEC_2, Ward.MARTIN_0900);   // overlaps A00001 at 09:00
        app.console.cancelAppointment("A00003");
        app.console.switchUser("cadmin");
        app.console.defineResourceRequirement("ST1", "Exam room", 2);
        assertEquals(List.of("ST1|Exam room|2"), requirements());
        assertEquals(List.of(), st1Slots(), "no room left at 09:00 or 09:30");
    }

    @Test
    void aRequirementChangedByAnotherProgramIsRecheckedBeforeBooking() {
        room(1, 1);
        app.console.startNewBooking("PT1");
        app.console.specifyService("ST1", Ward.DEC_2, Ward.DEC_2);
        app.console.selectTimeSlot(Ward.MARTIN_0900);
        try (TestApp other = Clinic.open(file)) {
            other.console.switchUser("cadmin");
            other.console.addResource("Otoscope", ResourceType.EQUIPMENT, 1, "Main Clinic");
            other.console.defineResourceRequirement("ST1", "Otoscope", 1);
        }
        assertEquals("the resource requirements of Family medicine consultation were changed in another session; "
                + "the data was reloaded, search again", message(() -> app.console.confirmAppointment()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(2, app.reg().serviceTypes().find("ST1").getRequirements().size(), "memory was reloaded");
        assertEquals("A00001", Ward.book(app, "PT1", "ST1", Ward.DEC_2, Ward.MARTIN_0900));
        assertEquals(2, app.count("SELECT COUNT(*) FROM appointment_resources"), "the room and the otoscope");

        // the other way round: a booking made meanwhile by another program is counted by the D-09 check
        app.console.switchUser("cadmin");
        try (TestApp other = Clinic.open(file)) {
            Ward.book(other, "PT2", "ST1", Ward.DEC_2, Ward.TREMBLAY_0930);
        }
        app.console.addResource("Scale", ResourceType.EQUIPMENT, 1, "Main Clinic");
        app.console.defineResourceRequirement("ST1", "Scale", 1);   // back-to-back: allowed
        assertEquals(List.of("ST1|Exam room|1", "ST1|Otoscope|1", "ST1|Scale|1"), requirements());
    }

    @Test
    void aFailedRequirementChangeLeavesNothingChanged() {
        app.console.addResource("Exam room", ResourceType.ROOM, 2, "Main Clinic");
        app.console.defineResourceRequirement("ST1", "Exam room", 1);
        Clinic.failOn(file, "BEFORE UPDATE ON resource_requirements");
        assertThrows(PersistenceException.class, () -> app.console.defineResourceRequirement("ST1", "Exam room", 2));
        Clinic.dropTrigger(file);
        assertEquals(List.of("ST1|Exam room|1"), requirements());
        assertEquals(1, app.reg().serviceTypes().find("ST1").getQuantityNeeded(app.reg().resources().find("Exam room")));

        Clinic.failOn(file, "BEFORE INSERT ON resources");
        assertThrows(PersistenceException.class, () -> app.console.addResource("Bed", ResourceType.EQUIPMENT, 1, null));
        Clinic.dropTrigger(file);
        assertNull(app.reg().resources().find("Bed"));
        app.console.addResource("Bed", ResourceType.EQUIPMENT, 1, null);
        assertEquals(2, app.count("SELECT COUNT(*) FROM resources"));
    }
}
