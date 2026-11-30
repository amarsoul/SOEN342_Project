package ats.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Priority;
import ats.domain.Registries;
import ats.domain.SystemDate;
import ats.domain.TimeSlot;
import ats.domain.WaitingListEntry;
import ats.domain.WaitingListEntry.Status;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// WaitingListMapper.loadAll through DataLoader: rows of every status, written by another program, are
// restored with their identities (patient, requester, criteria, offered slot, resulting appointment);
// an Offered entry holds its slot again (TimeSlot.offer), and loading writes nothing.
class WaitingListLoadingTest {

    @TempDir
    Path tmp;
    private Path file;

    @BeforeEach
    void importedAndBooked() {
        file = tmp.resolve("ats.db");
        SystemDate.setToday(LocalDate.of(2026, 11, 30));
        SystemDate.setTime(LocalTime.of(9, 5));
        try (TestApp app = TestApp.start(file)) {
            app.importSample();
            assertEquals("A00001", app.book("PT1", "ST1", LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), "S0009"));
        }
        String insert = "INSERT INTO waiting_list_entries(patient_id, added_by_user_id, requested_professional_id, "
                + "requested_specialty_id, requested_service_type_id, from_date, to_date, reason, priority, status, "
                + "date_requested, offered_slot_id, resulting_appointment_id) SELECT p.id, u.id, ";
        String from = " FROM patients p, user_accounts u WHERE u.username = 'admin' AND p.patient_code = ";
        exec(insert + "(SELECT id FROM healthcare_professionals WHERE professional_code = 'HP1'), NULL, NULL, NULL, NULL, "
                        + "'Sooner if possible', 'HIGH', 'WAITING', '2026-11-29T08:00:00', NULL, NULL" + from + "'PT2'",
                insert + "(SELECT id FROM healthcare_professionals WHERE professional_code = 'HP1'), NULL, "
                        + "(SELECT id FROM service_types WHERE service_code = 'ST1'), NULL, NULL, 'Back pain', 'URGENT', "
                        + "'OFFERED', '2026-11-29T09:00:00', (SELECT id FROM time_slots WHERE slot_code = 'S0010'), NULL"
                        + from + "'PT3'",
                insert + "NULL, (SELECT id FROM medical_specialties WHERE name = 'Cardiology'), NULL, NULL, NULL, "
                        + "'Follow-up', 'ROUTINE', 'OFFER_DECLINED', '2026-11-28T10:00:00', NULL, NULL" + from + "'PT2'",
                insert + "NULL, NULL, NULL, '2026-11-30', '2026-12-04', 'Any time this week', 'ROUTINE', 'SCHEDULED', "
                        + "'2026-11-27T11:30:00', NULL, (SELECT id FROM appointments WHERE appointment_number = 'A00001')"
                        + from + "'PT1'",
                insert + "NULL, NULL, NULL, '2026-12-01', '2026-12-02', 'No longer needed', 'URGENT', 'REMOVED', "
                        + "'2026-11-26T12:00:00', NULL, NULL" + from + "'PT3'");
    }

    @AfterEach
    void clock() {
        SystemDate.setTime(null);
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

    private byte[] digest() {
        try {
            return MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void everyStatusIsRestoredWithItsIdentities() {
        Registries reg = load();
        List<WaitingListEntry> all = reg.waitingList().getAll();
        assertEquals(List.of(Status.WAITING, Status.OFFERED, Status.OFFER_DECLINED, Status.SCHEDULED, Status.REMOVED),
                all.stream().map(WaitingListEntry::getStatus).toList());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), all.stream().map(WaitingListEntry::getDbId).toList(),
                "the database id is the entry id");

        WaitingListEntry waiting = reg.waitingList().find(1);
        assertSame(reg.patients().find("PT2"), waiting.getPatient());
        assertSame(reg.users().find("admin"), waiting.getAddedBy());
        assertSame(reg.professionals().find("HP1"), waiting.getRequestedProfessional());
        assertEquals(Priority.HIGH, waiting.getPriority());
        assertEquals(LocalDateTime.of(2026, 11, 29, 8, 0), waiting.getDateRequested());
        assertEquals("Sooner if possible", waiting.getReason());

        WaitingListEntry declined = reg.waitingList().find(3);
        assertSame(reg.specialties().find("Cardiology"), declined.getRequestedSpecialty());
        assertNull(declined.getOfferedSlot());

        WaitingListEntry scheduled = reg.waitingList().find(4);
        assertSame(reg.appointments().find("A00001"), scheduled.getAppointment());
        assertEquals(LocalDate.of(2026, 11, 30), scheduled.getFromDate());
        assertEquals(LocalDate.of(2026, 12, 4), scheduled.getToDate());

        assertEquals(List.of(2L, 1L), reg.waitingList().active().stream().map(WaitingListEntry::getDbId).toList(),
                "Waiting and Offered entries, URGENT first");
        assertEquals(List.of(1L, 3L), reg.waitingList().forPatient(reg.patients().find("PT2")).stream()
                .map(WaitingListEntry::getDbId).toList());
    }

    @Test
    void anOfferedEntryHoldsItsSlotAgain() {
        Registries reg = load();
        WaitingListEntry offered = reg.waitingList().find(2);
        TimeSlot s0010 = reg.timeSlots().find("S0010");
        assertSame(s0010, offered.getOfferedSlot());
        assertSame(offered, s0010.getOffer());
        assertSame(reg.serviceTypes().find("ST1"), offered.getRequestedServiceType());
        assertTrue(s0010.isAvailable(), "offered, not occupied");
        for (TimeSlot ts : reg.timeSlots().getAll()) {
            if (ts != s0010) {
                assertNull(ts.getOffer(), ts.getId());
            }
        }
        assertTrue(reg.waitingList().eligibleFor(s0010, null).stream().noneMatch(w -> w == offered),
                "an Offered entry is not offered a second slot");
    }

    @Test
    void loadingWritesNothing() {
        byte[] before = digest();
        load();
        load();
        assertArrayEquals(before, digest());
        assertEquals(5, TestApp.count(file, "SELECT COUNT(*) FROM waiting_list_entries"));
    }
}
