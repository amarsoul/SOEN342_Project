package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Availability;
import ats.domain.DomainException;
import ats.domain.HealthcareProfessional;
import ats.domain.Repetition;
import ats.domain.SlotPeriod;
import ats.domain.TimeSlot;
import ats.persistence.PersistenceException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// E. UC5 make availability (CO22-CO25) with the database: T8 (all or nothing), recurrence, overlap
// skipping, the full CO23 preview, restart and slot numbering.
class AvailabilityTest {

    private static final LocalTime NINE = LocalTime.of(9, 0);
    private static final LocalTime TEN = LocalTime.of(10, 0);
    private static final LocalDate MON_NOV_30 = LocalDate.of(2026, 11, 30);
    private static final LocalDate FRI_DEC_11 = LocalDate.of(2026, 12, 11);

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = TestApp.start(file);
        // one existing slot of Dr. Tremblay (HP1): 30 November 09:00-09:30
        app.console.importAvailability(TestApp.writeCsv(tmp, "one.csv",
                "First Name,Last Name,Title,Specialty,Date,Start,End",
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-11-30,09:00,09:30").toString());
    }

    @AfterEach
    void stop() {
        app.close();
        TestApp.assertIntegrity(file);
    }

    private Console.Preview weeklyMonWed() {
        app.console.startAvailability("HP1");
        return app.console.specifyAvailability("Main Clinic", MON_NOV_30, FRI_DEC_11, Repetition.WEEKLY,
                Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), null, NINE, TEN, 30);
    }

    @Test
    void previewListsEveryPeriodAndTheOverlap() {
        Console.Preview preview = weeklyMonWed();
        assertEquals(List.of(
                "2026-11-30 09:00-09:30", "2026-11-30 09:30-10:00", "2026-12-02 09:00-09:30", "2026-12-02 09:30-10:00",
                "2026-12-07 09:00-09:30", "2026-12-07 09:30-10:00", "2026-12-09 09:00-09:30", "2026-12-09 09:30-10:00"),
                preview.periods().stream().map(SlotPeriod::toString).toList());
        assertEquals(List.of(new SlotPeriod(MON_NOV_30, NINE, LocalTime.of(9, 30))), preview.overlapping());
        assertEquals(0, app.count("SELECT COUNT(*) FROM availabilities"), "a preview stores nothing");

        assertEquals(7, app.console.confirmAvailability(), "the overlapping period is skipped");
        assertEquals(1, app.count("SELECT COUNT(*) FROM availabilities"));
        assertEquals(List.of("1", "3"), app.rows("SELECT day_of_week FROM availability_days ORDER BY day_of_week"));
        assertEquals(8, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(7, app.count("SELECT COUNT(*) FROM time_slots WHERE availability_id IS NOT NULL"));
        assertEquals(List.of("S0002|2026-11-30|09:30|10:00", "S0003|2026-12-02|09:00|09:30"),
                app.rows("SELECT slot_code, slot_date, start_time, end_time FROM time_slots WHERE availability_id IS NOT NULL "
                        + "ORDER BY id LIMIT 2"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'make availability'"));
    }

    @Test
    void answeringNoCreatesNothing() {
        weeklyMonWed();
        app.console.cancelAvailability();
        assertEquals(0, app.count("SELECT COUNT(*) FROM availabilities"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(1, app.reg().timeSlots().getAll().size());
        assertThrows(DomainException.class, app.console::confirmAvailability);
    }

    @Test
    void dailyAndMonthlyRecurrencePersistAndSurviveRestart() {
        app.console.startAvailability("HP1");
        app.console.specifyAvailability("Main Clinic", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 16),
                Repetition.DAILY, Set.of(), null, NINE, TEN, 60);
        assertEquals(3, app.console.confirmAvailability());
        app.console.startAvailability("HP1");
        app.console.specifyAvailability("Main Clinic", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 3, 31),
                Repetition.MONTHLY, Set.of(), 15, LocalTime.of(14, 0), LocalTime.of(15, 0), 30);
        assertEquals(6, app.console.confirmAvailability());   // 15 Jan, 15 Feb, 15 Mar x 2

        app.close();
        app = TestApp.start(file);
        HealthcareProfessional hp1 = app.reg().professionals().find("HP1");
        assertEquals(2, hp1.getAvailabilities().size());
        Availability monthly = hp1.getAvailabilities().get(1);
        assertEquals(Repetition.MONTHLY, monthly.getRepetition());
        assertEquals(15, monthly.getDayOfMonth());
        assertEquals(LocalTime.of(14, 0), monthly.getStartTime());
        assertEquals(30, monthly.getSlotDurationMinutes());
        assertSame(hp1, monthly.getProfessional());
        assertSame(app.reg().locations().find("Main Clinic"), monthly.getLocation());
        long fromMonthly = hp1.getTimeSlots().stream().filter(ts -> ts.getAvailability() == monthly).count();
        assertEquals(6, fromMonthly);
        assertEquals(10, app.reg().timeSlots().getAll().size());
        assertEquals(1, app.weekly("HP1", LocalDate.of(2027, 4, 5), LocalDate.of(2027, 4, 5),
                Set.of(DayOfWeek.MONDAY), "09:00", "09:30", 30));
        assertEquals("S0011", app.reg().timeSlots().getAll().get(10).getId(), "numbering continues after a restart");
    }

    @Test
    void invalidAvailabilityStoresNothing() {
        app.console.startAvailability("HP1");
        assertThrows(DomainException.class, () -> app.console.specifyAvailability("Main Clinic", MON_NOV_30, FRI_DEC_11,
                Repetition.MONTHLY, Set.of(), null, NINE, TEN, 30));
        assertThrows(DomainException.class, () -> app.console.specifyAvailability("Main Clinic", MON_NOV_30, FRI_DEC_11,
                Repetition.DAILY, Set.of(), null, TEN, NINE, 30));
        assertThrows(DomainException.class, () -> app.console.specifyAvailability("Nowhere", MON_NOV_30, FRI_DEC_11,
                Repetition.DAILY, Set.of(), null, NINE, TEN, 30));
        assertThrows(DomainException.class, app.console::confirmAvailability, "not specified");
        assertEquals(0, app.count("SELECT COUNT(*) FROM availabilities"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM time_slots"));
    }

    @Test
    void failedConfirmationKeepsNoPhantomSlots() throws SQLException {
        weeklyMonWed();   // preview: 7 new slots
        // meanwhile another program creates a slot for HP1 on 9 December 09:30-10:00
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = raw.createStatement()) {
            s.execute("INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                    + "VALUES ('S0050', 1, 1, '2026-12-09', '09:30', '10:00')");
        }
        PersistenceException e = assertThrows(PersistenceException.class, app.console::confirmAvailability);
        assertTrue(e.getMessage().contains("overlaps"), e.getMessage());

        // nothing of the availability was stored
        assertEquals(0, app.count("SELECT COUNT(*) FROM availabilities"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM availability_days"));
        assertEquals(2, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'make availability'"));
        // memory was reloaded: no phantom slots or availability, the other program's slot is known
        HealthcareProfessional hp1 = app.reg().professionals().find("HP1");
        assertEquals(0, hp1.getAvailabilities().size());
        assertEquals(List.of("S0001", "S0050"), hp1.getTimeSlots().stream().map(TimeSlot::getId).toList());
        assertEquals(2, app.reg().timeSlots().getAll().size());
        assertThrows(DomainException.class, app.console::confirmAvailability, "the unfinished availability was discarded");

        // the user tries again: the new preview skips both overlaps and the ids continue after S0050
        Console.Preview again = weeklyMonWed();
        assertEquals(2, again.overlapping().size());
        assertEquals(6, app.console.confirmAvailability());
        assertEquals("S0051", app.reg().timeSlots().getAll().get(1).getId());
    }
}
