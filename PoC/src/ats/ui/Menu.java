package ats.ui;
import ats.controller.Console;
import ats.domain.*;
import ats.persistence.Database;
import ats.persistence.PersistenceException;
import ats.persistence.Seeder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Scanner;
import java.util.Set;

// this is the console menu, it reads user input and call the controller
public class Menu {

    // default database file, relative to the folder the program is started from (PoC/)
    public static final Path DEFAULT_DATABASE = Path.of("data", "ats.db");
    // until log in exists (Phase 3a, D-08) the console works as the seeded staff account
    private static final String USER = "admin";

    private final Console console;
    private final Scanner in;

    public Menu(Console console){
        this(console, new Scanner(System.in));
    }

    public Menu(Console console, Scanner in){
        this.console = console;
        this.in = in;
    }


    public static void main(String[] args) {
        int status = launch(args);
        if (status != 0) {
            System.exit(status);
        }
    }

    // start-up (ARCHITECTURE-PROPOSAL.md section 6): options, date, database, schema, seed, load, menu.
    // returns the exit status (0 = normal exit)
    public static int launch(String[] args) {
        Path dbFile = DEFAULT_DATABASE;
        boolean reset = false;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--today" -> SystemDate.setToday(LocalDate.parse(value(args, ++i, "--today")));
                    case "--db" -> dbFile = Path.of(value(args, ++i, "--db"));
                    case "--reset" -> reset = true;
                    default -> throw new IllegalArgumentException("unknown option " + args[i]);
                }
            }
        } catch (RuntimeException e) {
            System.out.println("Error: " + e.getMessage());
            System.out.println("Usage: java -jar target/ats.jar [--today YYYY-MM-DD] [--db FILE] [--reset]");
            return 2;
        }

        Scanner in = new Scanner(System.in);
        if (reset && !resetDatabase(dbFile, in)) {
            return 1;
        }

        try (Database db = Database.openFile(dbFile)) {
            if (Seeder.initialize(db) == Seeder.Outcome.NEW_DATABASE_SEEDED) {
                System.out.println("New database " + dbFile + " created with the starting data.");
            } else {
                System.out.println("Database " + dbFile + " loaded.");
            }
            Console console = Console.open(db, USER);
            new Menu(console, in).run();
            return 0;
        } catch (PersistenceException e) {
            System.out.println("Error: cannot use the database " + dbFile + ": " + e.getMessage());
            return 1;
        }
    }

    private static String value(String[] args, int i, String option) {
        if (i >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[i];
    }

    // --reset: deletes the selected database file (and its SQLite journal files) after the user types
    // yes. Only a SQLite file is deleted; a folder or any other file is refused.
    static boolean resetDatabase(Path dbFile, Scanner in) {
        if (!Files.exists(dbFile)) {
            System.out.println("Reset: " + dbFile + " does not exist yet, a new database will be created.");
            return true;
        }
        if (!Files.isRegularFile(dbFile) || !isSqliteFile(dbFile)) {
            System.out.println("Reset refused: " + dbFile + " is not a SQLite database file. Nothing was deleted.");
            return false;
        }
        System.out.print("Reset: delete " + dbFile.toAbsolutePath() + " and ALL its data? Type yes to confirm: ");
        if (!in.hasNextLine() || !in.nextLine().trim().equalsIgnoreCase("yes")) {
            System.out.println("Reset cancelled. Nothing was deleted.");
            return false;
        }
        try {
            for (String suffix : new String[]{"", "-journal", "-wal", "-shm"}) {
                Files.deleteIfExists(Path.of(dbFile + suffix));
            }
        } catch (IOException e) {
            System.out.println("Reset failed: " + e.getMessage());
            return false;
        }
        System.out.println("Deleted " + dbFile + ".");
        return true;
    }

    private static boolean isSqliteFile(Path file) {
        try (InputStream s = Files.newInputStream(file)) {
            // only a file that starts with the full 16-byte SQLite header passes; an empty file does not
            byte[] header = s.readNBytes(16);
            return header.length == 16 && new String(header, StandardCharsets.US_ASCII).equals("SQLite format 3\0");
        } catch (IOException e) {
            return false;
        }
    }



    private void run() {
        System.out.println("=== Appointment Tracking System - PoC ===");
        System.out.println("Today is " + SystemDate.today());

        boolean running = true;
        while (running) {
            System.out.println();
            System.out.println("1. Import availability from CSV");
            System.out.println("2. Export availability to CSV");
            System.out.println("3. Search availability");
            System.out.println("4. Make availability");
            System.out.println("5. Book an appointment");
            System.out.println("0. Exit");

            String choice;
            try {
                choice = ask("Choice");
            } catch (EndOfInput e) {
                System.out.println();
                break;
            }

            try {
                switch (choice) {
                    case "1":
                        importAvailability();
                        break;
                    case "2":
                        exportAvailability();
                        break;
                    case "3":
                        searchAvailability();
                        break;
                    case "4":
                        makeAvailability();
                        break;
                    case "5":
                        bookAppointment();
                        break;
                    case "0":
                        running = false;
                        break;
                    default:
                        System.out.println("Invalid choice");
                }
            } catch (DomainException | PersistenceException e) {
                System.out.println("Error: " + e.getMessage());
            } catch (EndOfInput e) {
                // input closed (end of a script or Ctrl+D): leave like option 0, nothing unfinished is saved
                System.out.println();
                running = false;
            } catch (RuntimeException e) {
                System.out.println("Error: invalid input");
            }
        }
    }


    private void importAvailability(){
        Console.ImportReport report = console.importAvailability(ask("CSV file path"));
        System.out.println(report.imported() + " slots imported, " + report.rejected().size() + " rows rejected.");
        for (String r : report.rejected()) {
            System.out.println("  rejected " + r);
        }
    }

    private void exportAvailability() {
        String path = ask("Destination file path");
        int rows = console.exportAvailability(path);
        System.out.println(rows + " rows written to " + path);
    }



    private void searchAvailability() {
        System.out.println("Enter at least one criteria (press Enter to skip):");

        ServiceType st = null;
        String id = ask("Service type id");
        if (!id.isEmpty()) {
            st = console.findServiceType(id);
        }

        MedicalSpecialty ms = null;
        String name = ask("Specialty");
        if (!name.isEmpty()) {
            ms = console.findSpecialty(name);
        }

        HealthcareProfessional hp = null;
        String hpId = ask("Professional id");
        if (!hpId.isEmpty()) {
            hp = console.findProfessional(hpId);
        }

        LocalDate from = LocalDate.parse(ask("From date (YYYY-MM-DD)"));
        LocalDate to = LocalDate.parse(ask("To date (YYYY-MM-DD)"));

        List<TimeSlot> slots = console.searchAvailability(new AvailabilityCriteria(st, ms, hp), from, to);
        System.out.println(slots.size() + " available slots:");
        for (TimeSlot ts : slots){
            System.out.println("  " + ts);
        }
    }


    private void makeAvailability() {
        for (HealthcareProfessional hp : console.getProfessionals()) {
            System.out.println("  " + hp);
        }
        HealthcareProfessional hp = console.startAvailability(ask("Professional id"));
        System.out.println("Availability for " + hp.getFullName());

        try {
            String location = ask("Clinic location");
            LocalDate from = LocalDate.parse(ask("From date (YYYY-MM-DD)"));
            LocalDate to = LocalDate.parse(ask("To date (YYYY-MM-DD)"));

            String rep = ask("Repetition (D = daily, W = weekly, M = monthly)").toUpperCase();
            Repetition repetition;
            Set<DayOfWeek> days = new HashSet<>();
            Integer dayOfMonth = null;

            if (rep.equals("D")) {
                repetition = Repetition.DAILY;
            } else if (rep.equals("W")) {
                repetition = Repetition.WEEKLY;
                for (String d : ask("Days of week (ex: MON,WED)").split(",")) {
                    days.add(parseDay(d));
                }
            } else if (rep.equals("M")) {
                repetition = Repetition.MONTHLY;
                dayOfMonth = Integer.parseInt(ask("Day of month (1-31)"));
            } else {
                throw new DomainException("unknown repetition " + rep);
            }

            LocalTime start = parseTime(ask("Start time (HH:MM)"));
            LocalTime end = parseTime(ask("End time (HH:MM)"));
            int duration = Integer.parseInt(ask("Slot duration in minutes"));

            Console.Preview preview = console.specifyAvailability(location, from, to, repetition, days, dayOfMonth, start, end, duration);
            printPreview(preview);

            if (ask("Confirm (y/n)").equalsIgnoreCase("y")) {
                int created = console.confirmAvailability();
                System.out.println("Saved: " + created + " time slots created.");
            } else {
                console.cancelAvailability();
                System.out.println("Cancelled.");
            }
        } catch (RuntimeException e) {
            console.cancelAvailability();
            throw e;
        }
    }



    // CO23: every proposed slot (date, start, end) and the overlapping ones, before the user confirms
    private void printPreview(Console.Preview preview) {
        System.out.println("Preview: " + preview.periods().size() + " slots will be generated.");
        for (SlotPeriod p : preview.periods()) {
            System.out.println("  " + p.date() + " " + p.start() + "-" + p.end()
                    + (preview.overlapping().contains(p) ? "  (overlaps an existing slot, skipped)" : ""));
        }
        if (!preview.overlapping().isEmpty()) {
            System.out.println(preview.overlapping().size() + " slots overlap existing ones and will be skipped:");
            for (SlotPeriod p : preview.overlapping()) {
                System.out.println("  " + p.date() + " " + p.start() + "-" + p.end());
            }
        }
        System.out.println((preview.periods().size() - preview.overlapping().size()) + " new time slots will be created.");
    }



    private void bookAppointment(){
        List<Patient> found = console.searchPatients(ask("Search patient (RAMQ, birth date, phone or name)"));
        for (Patient p : found) {
            System.out.println("  " + p);
        }

        String patientId;
        if (found.size() == 1) {
            patientId = found.get(0).getPatientId();
        } else {
            patientId = ask("Patient id");
        }
        System.out.println("Booking for " + console.startNewBooking(patientId));

        try {
            for (ServiceType st : console.getServiceTypes()) {
                System.out.println("  " + st);
            }
            String serviceId = ask("Service type id");
            LocalDate from = LocalDate.parse(ask("From date (YYYY-MM-DD)"));
            LocalDate to = LocalDate.parse(ask("To date (YYYY-MM-DD)"));

            List<TimeSlot> slots = console.specifyService(serviceId, from, to);
            for (TimeSlot ts : slots) {
                System.out.println("  " + ts);
            }

           // ask until a slot is accepted or n to cancel
            while (true) {
                String slotId = ask("Slot id (or n to cancel)");
                if (slotId.equalsIgnoreCase("n")) {
                    console.cancelBooking();
                    System.out.println("Booking cancelled.");
                    return;
                }
                try {
                    System.out.println(console.selectTimeSlot(slotId));
                    break;
                } catch (DomainException e) {
                    System.out.println("Error: " + e.getMessage());
                }
            }

            if (ask("Confirm (y/n)").equalsIgnoreCase("y")) {
                System.out.println("Appointment confirmed. Number: " + console.confirmAppointment());
            } else {
                console.cancelBooking();
                System.out.println("Booking cancelled.");
            }
        } catch (RuntimeException e) {
            console.cancelBooking();
            throw e;
        }
    }


    // the input ended (before, nextLine() threw and the menu loop printed "invalid input" forever)
    private static final class EndOfInput extends RuntimeException {
        EndOfInput() {
            super("end of input");
        }
    }

    // read one line from user
    private String ask(String prompt) {
        System.out.print(prompt + ": ");
        if (!in.hasNextLine()) {
            throw new EndOfInput();
        }
        return in.nextLine().trim();
    }

    private LocalTime parseTime(String t){
        t = t.replace(" ", "");
        if (t.length() == 4) {
            t = "0" + t;
        }
        return LocalTime.parse(t);
    }

    private DayOfWeek parseDay(String d) {
        String day = d.trim().toUpperCase();
        for (DayOfWeek dow : DayOfWeek.values()) {
            if (dow.name().startsWith(day)) {
                return dow;
            }
        }
        throw new DomainException("unknown day " + d);
    }

}