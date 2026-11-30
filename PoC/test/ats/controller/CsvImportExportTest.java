package ats.controller;

import static ats.TestApp.NOV_30;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.DomainException;
import ats.domain.HealthcareProfessional;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// F. CSV import (CO26, T7: one transaction, a savepoint per row, D-14) and export (CO27).
class CsvImportExportTest {

    private static final String HEADER = "First Name,Last Name,Title,Specialty,Date,Start,End";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = TestApp.start(file);
    }

    @AfterEach
    void stop() {
        app.close();
        TestApp.assertIntegrity(file);
    }

    private Console.ImportReport importLines(String name, String... lines) {
        return app.console.importAvailability(TestApp.writeCsv(tmp, name, lines).toString());
    }

    @Test
    void sampleImportIsStoredAndSurvivesRestart() {
        Console.ImportReport report = app.importSample();
        assertEquals(14, report.imported());
        assertEquals(List.of(), report.rejected());
        assertEquals(14, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(5, app.count("SELECT COUNT(*) FROM healthcare_professionals"));
        assertEquals(5, app.count("SELECT COUNT(*) FROM medical_specialties"));   // 3 seeded + Dermatology, Orthopedics
        assertEquals(List.of("ST1|HP1", "ST2|HP2", "ST3|HP3"), app.rows("SELECT s.service_code, h.professional_code "
                + "FROM service_providers p JOIN service_types s ON s.id = p.service_type_id "
                + "JOIN healthcare_professionals h ON h.id = p.professional_id ORDER BY 1, 2"));
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'import availability'"));

        app.close();
        app = TestApp.start(file);
        assertEquals(14, app.reg().timeSlots().getAll().size());
        assertEquals(5, app.reg().professionals().getAll().size());
        HealthcareProfessional hp2 = app.reg().professionals().find("HP2");
        assertTrue(app.reg().serviceTypes().find("ST2").getProviders().contains(hp2));
        assertEquals("Cardiology", hp2.getMainSpecialty().getName());
        assertTrue(hp2.practisesAt(app.reg().locations().find("Main Clinic")));
    }

    @Test
    void reimportIsRejectedWithoutDuplicates() {
        app.importSample();
        Console.ImportReport again = app.importSample();
        assertEquals(0, again.imported());
        assertEquals(14, again.rejected().size());
        assertTrue(again.rejected().get(0).contains("overlaps an existing slot"), again.rejected().get(0));
        assertEquals(14, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(5, app.count("SELECT COUNT(*) FROM healthcare_professionals"));
        assertEquals(5, app.count("SELECT COUNT(*) FROM medical_specialties"));
        assertEquals(5, app.reg().professionals().getAll().size());

        app.close();      // also after a restart
        app = TestApp.start(file);
        assertEquals(0, app.importSample().imported());
        assertEquals(14, app.count("SELECT COUNT(*) FROM time_slots"));
    }

    @Test
    void rejectedRowLeavesNoNewProfessionalOrSpecialty() {
        // Iteration II defect: a row without a location created its professional before failing
        Console.ImportReport report = importLines("loc.csv", HEADER + ",Location",
                "Zoe,Martin,Dr.,Neurology,2026-12-03,10:00,10:30,",
                "Paul,Tran,Dr.,Family Medicine,2026-12-03,10:00,10:30,Main Clinic");
        assertEquals(1, report.imported());
        assertTrue(report.rejected().get(0).startsWith("row 2: malformed (missing Location)"), report.rejected().toString());
        assertNull(app.reg().professionals().findByName("Zoe", "Martin"));
        assertNull(app.reg().specialties().find("Neurology"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM healthcare_professionals WHERE last_name = 'Martin'"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM medical_specialties WHERE name = 'Neurology'"));
        assertEquals("HP1", app.reg().professionals().findByName("Paul", "Tran").getId(), "no code was used up");
    }

    @Test
    void rowRefusedByTheDatabaseIsRolledBackToItsSavepoint() throws SQLException {
        importLines("one.csv", HEADER, "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-12-03,09:00,09:30");
        // another program adds a slot for HP1 that this program does not know about
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + file); Statement s = raw.createStatement()) {
            s.execute("INSERT INTO time_slots(slot_code, professional_id, location_id, slot_date, start_time, end_time) "
                    + "VALUES ('S0007', 1, 1, '2026-12-04', '09:00', '09:30')");
        }
        // row 2 passes the checks in memory but the overlap trigger refuses it; it would also have
        // created the new specialty Sports Medicine and a new professional location link
        Console.ImportReport report = importLines("mixed.csv", HEADER + ",Location",
                "Am\u00e9lie,Tremblay,Dr.,Sports Medicine,2026-12-04,09:00,09:30,West Clinic",
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-12-04,10:00,10:30,Main Clinic");
        assertEquals(1, report.imported());
        assertTrue(report.rejected().get(0).contains("overlaps"), report.rejected().toString());

        assertEquals(0, app.count("SELECT COUNT(*) FROM medical_specialties WHERE name = 'Sports Medicine'"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM clinic_locations WHERE name = 'West Clinic'"));
        assertNull(app.reg().specialties().find("Sports Medicine"));
        assertNull(app.reg().locations().find("West Clinic"));
        HealthcareProfessional hp1 = app.reg().professionals().find("HP1");
        assertEquals(1, hp1.getSpecialties().size());
        assertEquals(1, hp1.getLocations().size());
        // the accepted row got the next free code after the one this program knew (S0002), and the
        // stored S0007 still blocks no other code
        assertEquals(List.of("S0001", "S0007", "S0002"), app.rows("SELECT slot_code FROM time_slots ORDER BY id"));
    }

    @Test
    void onlyValidRowsOfAMixedFileAreCommitted() {
        Console.ImportReport report = importLines("mixed.csv", HEADER,
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-12-03,09:00,09:30",
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-13-03,09:30,10:00",
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-12-03,11:00,10:30",
                "Am\u00e9lie,,Dr.,Family Medicine,2026-12-03,12:00,12:30",
                "Marc,Bouchard,Dr.,Cardiology,2026-12-03,09:00,10:00",
                "Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-12-03,09:15,09:45");
        assertEquals(2, report.imported());
        assertEquals(List.of("row 3: invalid date or time", "row 4: start is not before end",
                "row 5: malformed (missing Last Name)", "row 7: overlaps an existing slot of Am\u00e9lie Tremblay"),
                report.rejected());
        assertEquals(2, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(2, app.reg().timeSlots().getAll().size());
    }

    @Test
    void bookedRowsOfAnExportAreNotImportedAsFree() throws IOException {
        app.importSample();
        app.book("PT1", "ST1", NOV_30, NOV_30, "S0009");
        Path export = tmp.resolve("export.csv");
        assertEquals(14, app.console.exportAvailability(export.toString()));
        app.close();

        Path other = tmp.resolve("other.db");    // a fresh database imports the export
        app = TestApp.start(other);
        Console.ImportReport report = app.console.importAvailability(export.toString());
        assertEquals(13, report.imported());
        assertEquals(1, report.rejected().size());
        assertTrue(report.rejected().get(0).contains("booked slot not imported"), report.rejected().toString());
        assertEquals(0, app.count("SELECT COUNT(*) FROM time_slots WHERE slot_date = '2026-11-30' AND start_time = '09:00'"));
        app.close();
        TestApp.assertIntegrity(other);
        app = TestApp.start(file);

        Console.ImportReport unknown = importLines("status.csv", HEADER + ",Location,Status",
                "Paul,Tran,Dr.,Family Medicine,2026-12-03,10:00,10:30,Main Clinic,Maybe",
                "Paul,Tran,Dr.,Family Medicine,2026-12-03,11:00,11:30,Main Clinic,available",
                "Paul,Tran,Dr.,Family Medicine,2026-12-03,12:00,12:30,Main Clinic,");
        assertEquals(2, unknown.imported());
        assertEquals(List.of("row 2: unknown status Maybe"), unknown.rejected());
    }

    @Test
    void fileOrHeaderErrorChangesNothing() {
        long log = app.count("SELECT COUNT(*) FROM activity_log_entries");
        DomainException e = assertThrows(DomainException.class, () -> importLines("bad.csv",
                "First Name,Last Name,Title,Date,Start,End",
                "Am\u00e9lie,Tremblay,Dr.,2026-12-03,09:00,09:30"));
        assertEquals("missing column Specialty", e.getMessage());
        assertThrows(DomainException.class, () -> app.console.importAvailability(tmp.resolve("missing.csv").toString()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM time_slots"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM healthcare_professionals"));
        assertEquals(log, app.count("SELECT COUNT(*) FROM activity_log_entries"));
    }

    // ------------------------------------------------------------------ export

    @Test
    void exportShowsBookedSlotsAfterRestartAndIsLogged() throws IOException {
        app.importSample();
        app.book("PT1", "ST1", NOV_30, NOV_30, "S0009");
        app.close();
        app = TestApp.start(file);

        Path out = tmp.resolve("out").resolve("export.csv");
        assertEquals(14, app.console.exportAvailability(out.toString()));
        List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
        assertEquals("First Name,Last Name,Title,Specialty,Date,Start,End,Location,Status", lines.get(0));
        assertTrue(lines.contains("Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-11-30,09:00,09:30,Main Clinic,Booked"), lines.toString());
        assertTrue(lines.contains("Am\u00e9lie,Tremblay,Dr.,Family Medicine,2026-11-30,09:30,10:00,Main Clinic,Available"));
        assertEquals(1, lines.stream().filter(l -> l.endsWith(",Booked")).count());
        assertEquals(1, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'export availability'"));
    }

    @Test
    void failedExportWritesNoLogEntry() throws IOException {
        app.importSample();
        Path folder = Files.createDirectories(tmp.resolve("a-folder"));
        assertThrows(DomainException.class, () -> app.console.exportAvailability(folder.toString()));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'export availability'"));
        assertNotNull(app.reg());
    }
}
