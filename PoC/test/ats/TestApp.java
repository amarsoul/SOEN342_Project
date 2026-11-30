package ats;

import ats.controller.Console;
import ats.domain.Registries;
import ats.domain.SystemDate;
import ats.persistence.Database;
import ats.persistence.Seeder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

// One running "program" for the integration tests: a Database on a file in a JUnit temporary
// folder, initialised (schema + seed) and loaded into a Console exactly as Menu.launch does.
// Closing it and starting a new TestApp on the same file is a restart.
public final class TestApp implements AutoCloseable {

    public static final LocalDate TODAY = LocalDate.of(2026, 11, 17);
    public static final Path SAMPLE_CSV = Path.of("data", "availability.csv");   // tests run from PoC/

    public final Path file;
    public final Database db;
    public final Seeder.Outcome outcome;
    public final Console console;

    private TestApp(Path file) {
        SystemDate.setToday(TODAY);
        this.file = file;
        this.db = Database.openFile(file);
        try {
            this.outcome = Seeder.initialize(db);
            this.console = Console.open(db, "admin");
        } catch (RuntimeException e) {
            db.close();
            throw e;
        }
    }

    public static TestApp start(Path file) {
        return new TestApp(file);
    }

    public Registries reg() {
        return console.getRegistries();
    }

    @Override
    public void close() {
        db.close();
    }

    // ----------------------------------------------------------------- workflows used by many tests

    public static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

    public Console.ImportReport importSample() {
        return console.importAvailability(SAMPLE_CSV.toString());
    }

    // UC1 from CO2 to CO5; returns the appointment number
    public String book(String patientId, String serviceTypeId, LocalDate from, LocalDate to, String slotId) {
        console.startNewBooking(patientId);
        console.specifyService(serviceTypeId, from, to);
        console.selectTimeSlot(slotId);
        return console.confirmAppointment();
    }

    // UC5, weekly on the given days, at Main Clinic; returns the number of slots created
    public int weekly(String professionalId, LocalDate from, LocalDate to, java.util.Set<java.time.DayOfWeek> days,
                      String start, String end, int minutes) {
        console.startAvailability(professionalId);
        console.specifyAvailability("Main Clinic", from, to, ats.domain.Repetition.WEEKLY, days, null,
                java.time.LocalTime.parse(start), java.time.LocalTime.parse(end), minutes);
        return console.confirmAvailability();
    }

    // ----------------------------------------------------------------- independent SQL checks

    // a separate raw connection, so the checks see only what was committed
    public static long count(Path file, String sql) {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            return r.next() ? r.getLong(1) : 0;
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    public static List<String> rows(Path file, String sql) {
        List<String> result = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            int n = r.getMetaData().getColumnCount();
            while (r.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    row.append(i > 1 ? "|" : "").append(r.getString(i));
                }
                result.add(row.toString());
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
        return result;
    }

    public long count(String sql) {
        return count(file, sql);
    }

    public List<String> rows(String sql) {
        return rows(file, sql);
    }

    // foreign keys, integrity, duplicates: what must hold after every test
    public static void assertIntegrity(Path file) {
        check(count(file, "SELECT COUNT(*) FROM pragma_foreign_key_check") == 0, "foreign key violations");
        check(rows(file, "PRAGMA integrity_check").equals(List.of("ok")), "integrity_check failed");
        check(count(file, "SELECT COUNT(*) FROM (SELECT time_slot_id FROM appointments WHERE time_slot_id IS NOT NULL "
                + "GROUP BY time_slot_id HAVING COUNT(*) > 1)") == 0, "double booked slot");
        check(count(file, "SELECT COUNT(*) FROM (SELECT slot_code FROM time_slots GROUP BY slot_code HAVING COUNT(*) > 1)") == 0,
                "duplicate slot code");
        check(count(file, "SELECT COUNT(*) FROM appointments WHERE status = 'REQUESTED'") == 0,
                "an unfinished booking was stored");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static Path writeCsv(Path dir, String name, String... lines) {
        try {
            Path f = dir.resolve(name);
            Files.write(f, List.of(lines), StandardCharsets.UTF_8);
            return f;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
