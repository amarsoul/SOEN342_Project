package ats.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// H. The real program (Menu.launch, as started by java -jar) driven by scripted keyboard input,
// on a temporary database file, with restarts.
class MenuConsoleTest {

    @TempDir
    Path dir;

    private Path dbFile;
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
    void keepStreams() {
        dbFile = dir.resolve("ats.db");
        originalIn = System.in;
        originalOut = System.out;
    }

    @AfterEach
    void restoreStreams() {
        System.setIn(originalIn);
        System.setOut(originalOut);
    }

    private Run run(String input, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        int status;
        try {
            status = Menu.launch(args);
        } finally {
            System.setOut(originalOut);
            System.setIn(originalIn);
        }
        return new Run(status, out.toString(StandardCharsets.UTF_8));
    }

    private static String lines(String... lines) {
        return String.join("\n", lines) + "\n";
    }

    private static final String[] WEEKLY_HP1 = {
        "4", "HP1", "Main Clinic", "2026-12-07", "2026-12-16", "W", "MON,WED", "09:00", "10:00", "30"};

    private static String[] with(String[] a, String... more) {
        String[] r = new String[a.length + more.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(more, 0, r, a.length, more.length);
        return r;
    }

    @Test
    void fiveFeaturesThenRestart() throws Exception {
        Path export1 = dir.resolve("export1.csv");
        Run first = run(lines(
                "1", TestApp.SAMPLE_CSV.toString(),
                String.join("\n", with(WEEKLY_HP1, "y")),
                "3", "ST1", "", "", "2026-11-17", "2026-11-30",
                "5", "Lavoie", "ST1", "2026-11-17", "2026-11-30", "S0009", "y",
                "2", export1.toString(),
                "0"), "--today", "2026-11-17", "--db", dbFile.toString());

        assertEquals(0, first.status());
        first.at("New database " + dbFile + " created with the starting data.");
        first.at("14 slots imported, 0 rows rejected.");
        int preview = first.at("Preview: 8 slots will be generated.");
        int lastDate = first.at("  2026-12-16 09:30-10:00");
        int count = first.at("8 new time slots will be created.");
        int confirm = first.out().indexOf("Confirm (y/n)", preview);
        assertTrue(preview < lastDate && lastDate < count && count < confirm, "the preview is printed before the confirmation");
        first.at("Saved: 8 time slots created.");
        first.at("2 available slots:");
        first.at("Appointment confirmed. Number: A00001");
        first.at("22 rows written to " + export1);
        assertEquals(22, Files.readAllLines(export1).size() - 1);

        // restart: options in the other order, same database
        Path export2 = dir.resolve("export2.csv");
        Run second = run(lines(
                String.join("\n", with(WEEKLY_HP1, "n")),
                "1", TestApp.SAMPLE_CSV.toString(),
                "5", "Lavoie", "ST1", "2026-11-30", "2026-11-30", "S0009", "S0010", "y",
                "2", export2.toString(),
                "0"), "--db", dbFile.toString(), "--today", "2026-11-17");

        assertEquals(0, second.status());
        second.at("Database " + dbFile + " loaded.");
        assertFalse(second.out().contains("created with the starting data"));
        second.at("8 slots overlap existing ones and will be skipped:");
        second.at("0 new time slots will be created.");
        second.at("Cancelled.");
        second.at("0 slots imported, 14 rows rejected.");
        second.at("Error: slot S0009 is not in the proposed list");
        second.at("Appointment confirmed. Number: A00002");
        second.at("22 rows written to " + export2);
        long booked = Files.readAllLines(export2).stream().filter(l -> l.endsWith(",Booked")).count();
        assertEquals(2, booked);

        assertEquals(22, TestApp.count(dbFile, "SELECT COUNT(*) FROM time_slots"));
        assertEquals(1, TestApp.count(dbFile, "SELECT COUNT(*) FROM availabilities"));
        assertEquals(2, TestApp.count(dbFile, "SELECT COUNT(*) FROM appointments"));
        assertEquals(1, TestApp.count(dbFile, "SELECT COUNT(*) FROM user_accounts"), "seeded only once");
        TestApp.assertIntegrity(dbFile);
    }

    @Test
    void answeringNoToThePreviewCreatesNothing() {
        // a new database has no professionals: they come from the CSV import
        Run r = run(lines("1", TestApp.SAMPLE_CSV.toString(), String.join("\n", with(WEEKLY_HP1, "n")), "0"),
                "--db", dbFile.toString(), "--today", "2026-11-17");
        assertEquals(0, r.status());
        assertTrue(r.at("  2026-12-07 09:00-09:30") < r.at("Confirm (y/n)"));
        r.at("Cancelled.");
        assertEquals(14, TestApp.count(dbFile, "SELECT COUNT(*) FROM time_slots"));
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM availabilities"));
        assertEquals(1, TestApp.count(dbFile, "SELECT COUNT(*) FROM activity_log_entries"), "only the import is logged");
    }

    @Test
    void endOfInputDuringABookingExitsWithoutSavingIt() {
        Run r = run(lines("1", TestApp.SAMPLE_CSV.toString(),
                "5", "Lavoie", "ST1", "2026-11-17", "2026-11-30", "S0009"),   // input ends before Confirm
                "--db", dbFile.toString(), "--today", "2026-11-17");
        assertEquals(0, r.status());
        assertEquals(14, TestApp.count(dbFile, "SELECT COUNT(*) FROM time_slots"));
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM appointments"));

        Run again = run(lines("5", "Lavoie", "ST1", "2026-11-30", "2026-11-30", "S0009", "y", "0"),
                "--today", "2026-11-17", "--db", dbFile.toString());
        again.at("Appointment confirmed. Number: A00001");
    }

    @Test
    void resetAsksAndOnlyDeletesTheSelectedDatabase() throws Exception {
        Path neighbour = dir.resolve("keep.txt");
        Files.writeString(neighbour, "unrelated");
        run(lines("1", TestApp.SAMPLE_CSV.toString(), "0"), "--db", dbFile.toString(), "--today", "2026-11-17");
        assertEquals(14, TestApp.count(dbFile, "SELECT COUNT(*) FROM time_slots"));

        Run no = run(lines("no", "0"), "--db", dbFile.toString(), "--reset");
        assertEquals(1, no.status());
        no.at("Reset cancelled. Nothing was deleted.");
        assertEquals(14, TestApp.count(dbFile, "SELECT COUNT(*) FROM time_slots"));

        Run yes = run(lines("yes", "0"), "--reset", "--today", "2026-11-17", "--db", dbFile.toString());
        assertEquals(0, yes.status());
        yes.at("Deleted " + dbFile + ".");
        yes.at("New database " + dbFile + " created with the starting data.");
        assertEquals(0, TestApp.count(dbFile, "SELECT COUNT(*) FROM time_slots"));
        assertEquals(3, TestApp.count(dbFile, "SELECT COUNT(*) FROM patients"));
        assertEquals("unrelated", Files.readString(neighbour));
    }

    @Test
    void resetRefusesAFileThatIsNotADatabase() throws Exception {
        Path notes = dir.resolve("notes.txt");
        Files.writeString(notes, "important notes");
        Run r = run(lines("yes", "0"), "--db", notes.toString(), "--reset");
        assertEquals(1, r.status());
        r.at("Reset refused: " + notes + " is not a SQLite database file. Nothing was deleted.");
        assertEquals("important notes", Files.readString(notes));

        Run folder = run(lines("yes", "0"), "--reset", "--db", dir.toString());
        assertEquals(1, folder.status());
        folder.at("Reset refused");
        assertTrue(Files.exists(notes));
    }

    @Test
    void resetRefusesAnEmptyFileEvenAfterYes() throws Exception {
        Path empty = dir.resolve("empty.txt");
        Files.createFile(empty);
        Run r = run(lines("yes", "0"), "--reset", "--db", empty.toString());
        assertEquals(1, r.status());
        r.at("Reset refused: " + empty + " is not a SQLite database file. Nothing was deleted.");
        assertFalse(r.out().contains("Deleted"));
        assertTrue(Files.exists(empty), "the empty file is still there");
        assertEquals(0, Files.size(empty), "and still empty");
    }

    @Test
    void notADatabaseIsReportedWithoutChangingIt() throws Exception {
        Path notes = dir.resolve("notes.txt");
        Files.writeString(notes, "important notes");
        Run r = run(lines("0"), "--db", notes.toString());
        assertEquals(1, r.status());
        r.at("Error: cannot use the database " + notes);
        assertEquals("important notes", Files.readString(notes));
    }

    @Test
    void badOptionsPrintTheUsage() {
        Run unknown = run("", "--database", dbFile.toString());
        assertEquals(2, unknown.status());
        unknown.at("Error: unknown option --database");
        unknown.at("Usage: java -jar target/ats.jar");
        Run missing = run("", "--today", "2026-11-17", "--db");
        assertEquals(2, missing.status());
        missing.at("--db needs a value");
        Run badDate = run("", "--today", "30-11-2026");
        assertEquals(2, badDate.status());
        assertFalse(Files.exists(dbFile), "no database is created when the options are wrong");
    }
}
