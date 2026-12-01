package ats.ui;
import ats.controller.Console;
import ats.controller.ReferralView;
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
    // default account (the seeded staff account); --user selects another existing account.
    // There is no password: this is a demo account selector, not authentication (D-08).
    public static final String DEFAULT_USER = "admin";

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
        String user = DEFAULT_USER;
        boolean reset = false;
        String clinicAdmin = null;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--today" -> SystemDate.setToday(LocalDate.parse(value(args, ++i, "--today")));
                    case "--db" -> dbFile = Path.of(value(args, ++i, "--db"));
                    case "--user" -> user = value(args, ++i, "--user");
                    case "--reset" -> reset = true;
                    case "--setup-clinic-admin" -> clinicAdmin = value(args, ++i, "--setup-clinic-admin");
                    default -> throw new IllegalArgumentException("unknown option " + args[i]);
                }
            }
        } catch (RuntimeException e) {
            System.out.println("Error: " + e.getMessage());
            System.out.println("Usage: java -jar target/ats.jar [--today YYYY-MM-DD] [--db FILE] [--user USERNAME] [--reset]"
                    + " [--setup-clinic-admin USERNAME]");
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
            if (clinicAdmin != null) {
                // demo set-up only (no password, not authentication): the role CO35 and CO36 need
                System.out.println(Seeder.addClinicAdministrator(db, clinicAdmin)
                        ? "Demo set-up: clinic administrator account " + clinicAdmin.trim() + " created (no password)."
                        : "Demo set-up: " + clinicAdmin.trim() + " is already a clinic administrator account.");
            }
            Console console = Console.open(db, user);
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
            printMenu();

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
                    case "6":
                        registerArrival();
                        break;
                    case "7":
                        createProfessionalAccount();
                        break;
                    case "8":
                        consultation();
                        break;
                    case "9":
                        viewConsultation();
                        break;
                    case "10":
                        switchUser();
                        break;
                    case "11":
                        issueReferral();
                        break;
                    case "12":
                        recordExternalReferral();
                        break;
                    case "13":
                        pendingAppointments();
                        break;
                    case "14":
                        viewReferrals();
                        break;
                    case "15":
                        changeAppointment();
                        break;
                    case "16":
                        waitingList();
                        break;
                    case "17":
                        resources();
                        break;
                    case "18":
                        exportCalendar();
                        break;
                    case "19":
                        registerPatient();
                        break;
                    case "20":
                        requestAppointment();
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


    // the options of the current user's role; Console checks the role again for every operation
    private void printMenu() {
        UserAccount u = console.getCurrentUser();
        Role role = u.role();
        System.out.println();
        System.out.println("Current user: " + u + ", " + role + " (demo account selector, no password)");
        if (role.isAdministrative()) {
            System.out.println("1. Import availability from CSV");
            System.out.println("2. Export availability to CSV");
        }
        if (role.isAdministrative() || role == Role.HEALTHCARE_PROFESSIONAL) {
            System.out.println("3. Search availability");
        }
        if (role.isAdministrative()) {
            System.out.println("4. Make availability");
            System.out.println("5. Book an appointment");
            System.out.println("6. Register patient arrival");
            System.out.println("7. Create a professional user account");
        }
        if (role == Role.HEALTHCARE_PROFESSIONAL) {
            System.out.println("8. Start or resume a consultation");
            System.out.println("9. View a consultation");
        }
        System.out.println("10. Switch user (demo, no password)");
        if (role == Role.HEALTHCARE_PROFESSIONAL) {
            System.out.println("11. Issue a referral (UC3)");
        }
        if (role.isAdministrative()) {
            System.out.println("12. Record an external referral");
            System.out.println("13. Confirm or reject a pending appointment request");
        }
        if (role.isAdministrative() || role == Role.HEALTHCARE_PROFESSIONAL) {
            System.out.println("14. View a patient's referrals");
        }
        if (role.isAdministrative()) {
            System.out.println("15. Cancel or reschedule an appointment");
        }
        if (role.isAdministrative() || role == Role.PATIENT) {
            System.out.println("16. Waiting list" + (role == Role.PATIENT ? " (my requests)" : " and telephone offers"));
            // shown next to 16 (both roles): the lines 18, 19 and 0 stay together as before Task 11
            System.out.println("20. Request an appointment");
        }
        if (role.isAdministrative()) {
            System.out.println("17. Resources" + (role == Role.CLINIC_ADMINISTRATOR ? " and service requirements" : " (view)"));
            System.out.println("18. Export appointments to iCalendar (.ics)");
            System.out.println("19. Register a new patient");
        }
        System.out.println("0. Exit");
    }


    // Register Patient Arrival: search the patient, list today's appointments, select one
    private void registerArrival() {
        List<Patient> found = console.searchPatients(ask("Search patient (RAMQ, birth date, phone or name)"));
        for (Patient p : found) {
            System.out.println("  " + p);
        }
        String patientId = found.size() == 1 ? found.get(0).getPatientId() : ask("Patient id");
        List<Appointment> today = console.findTodaysAppointments(patientId);
        System.out.println("Appointments of " + patientId + " today:");
        for (Appointment a : today) {
            System.out.println("  " + a.getAppointmentNumber() + "  " + a.getStartTime() + "-" + a.getEndTime() + "  "
                    + a.getServiceType().getName() + "  " + a.getProfessional().getFullName() + "  " + a.getStatus());
        }
        System.out.println(console.registerArrival(ask("Appointment number")));
    }


    private void createProfessionalAccount() {
        for (HealthcareProfessional hp : console.getProfessionals()) {
            System.out.println("  " + hp);
        }
        UserAccount account = console.createProfessionalAccount(ask("Professional id"), ask("New username"));
        System.out.println("Account " + account.getUsername() + " created for " + account.getPerson().getFullName()
                + ". Start the program with --user " + account.getUsername() + " or use option 10.");
    }


    // Register Patient (Task 10): identification and contact details, optional insurance number and an
    // optional demo patient account; the system gives the patient id and opens the clinical record
    private void registerPatient() {
        console.requirePatientRegistrationAccess();
        System.out.println("Register a new patient (press Enter to skip an optional field)");
        String first = ask("First name");
        String last = ask("Last name");
        LocalDate born = parseDate(ask("Date of birth (YYYY-MM-DD)"));
        String phone = ask("Phone (optional)");
        String address = ask("Address (optional)");
        String insurance = ask("Health insurance number, RAMQ or private (optional)");
        String username = ask("Username of a demo patient account (optional, Enter for none)");
        Console.PatientRegistration r = console.registerPatient(new Console.NewPatient(first, last, phone, born,
                insurance, address, username));
        System.out.println(r.summary());
        System.out.println("Patient id: " + r.patientId() + "   Clinical record: " + r.recordNumber());
        if (r.username() != null) {
            System.out.println("Start the program with --user " + r.username() + " or use option 10 to work as this "
                    + "patient (account selection, not a log in).");
        }
    }


    private void switchUser() {
        for (UserAccount u : console.getUserAccounts()) {
            System.out.println("  " + u.getUsername() + "  " + u.role() + "  " + u.getPerson().getFullName());
        }
        UserAccount u = console.switchUser(ask("Username"));
        System.out.println("Now working as " + u + ". This selects an account; it is not a log in.");
    }


    // UC2: start (or resume) the consultation, then record it
    private void consultation() {
        List<Appointment> mine = console.getMyAppointmentsToday();
        System.out.println("Your appointments today:");
        for (Appointment a : mine) {
            System.out.println("  " + a.getAppointmentNumber() + "  " + a.getStartTime() + "-" + a.getEndTime() + "  "
                    + a.getPatient().getFullName() + "  " + a.getServiceType().getName() + "  " + a.getStatus());
        }
        if (mine.isEmpty()) {
            System.out.println("  none");
        }
        System.out.println(console.startConsultation(ask("Appointment number")));

        while (console.getCurrentConsultation() != null) {
            System.out.println();
            System.out.println("Consultation " + console.getCurrentConsultation().getAppointment().getAppointmentNumber());
            System.out.println("  1. Record observations");
            System.out.println("  2. Add a diagnosis");
            System.out.println("  3. Record treatment and follow-up recommendations");
            System.out.println("  4. Request a follow-up appointment");
            System.out.println("  5. Complete the consultation (optional additional notes)");
            System.out.println("  0. Back to the main menu (the consultation stays underway)");
            String choice = ask("Consultation choice");
            try {
                switch (choice) {
                    case "1" -> {
                        console.recordObservations(askText("Observations"));
                        System.out.println("Observations saved.");
                    }
                    case "2" -> System.out.println("Diagnosis saved: "
                            + console.addDiagnosis(ask("Diagnosis code (for example ICD-10)"), ask("Description")));
                    case "3" -> {
                        console.recordRecommendations(ask("Treatment recommendations (Enter to skip)"),
                                ask("Follow-up requirements (Enter to skip)"));
                        System.out.println("Recommendations saved.");
                    }
                    case "4" -> {
                        for (ServiceType st : console.getServiceTypes()) {
                            System.out.println("  " + st);
                        }
                        String id = ask("Service type id");
                        String frame = ask("From date (YYYY-MM-DD)") + " to " + ask("To date (YYYY-MM-DD)");
                        Appointment fa = console.requestFollowUp(id, frame);
                        System.out.println("Follow-up requested: " + fa.getServiceType().getName() + ", "
                                + fa.getPreferredTimeFrame() + ", status " + fa.getStatus()
                                + " (staff will assign a slot later).");
                    }
                    case "5" -> System.out.println(console.endConsultation(askText(
                            "Additional notes (optional)")));
                    case "0" -> {
                        return;
                    }
                    default -> System.out.println("Invalid choice");
                }
            } catch (DomainException | PersistenceException e) {
                System.out.println("Error: " + e.getMessage());
            }
        }
    }



    // UC3: the draft stays in this sub-menu until it is submitted or cancelled; an error (missing
    // information, specialty not offered, a failed save) keeps the draft so it can be corrected
    private void issueReferral() {
        String patientId = findPatientId();
        System.out.println("Referral for " + console.startReferral(patientId));
        try {
            while (console.getCurrentReferral() != null) {
                System.out.println();
                System.out.println("Draft: " + console.getCurrentReferral().describe());
                System.out.println("  1. Requested specialty");
                System.out.println("  2. Requested professional");
                System.out.println("  3. Clinical reason and priority");
                System.out.println("  4. Submit the referral");
                System.out.println("  0. Cancel the referral (nothing is saved)");
                String choice = ask("Referral choice");
                try {
                    switch (choice) {
                        case "1" -> {
                            for (MedicalSpecialty ms : console.getSpecialties()) {
                                System.out.println("  " + ms.getName());
                            }
                            List<HealthcareProfessional> hps = console.setRequestedSpecialty(ask("Specialty"));
                            System.out.println("Professionals practising it at the clinic:");
                            for (HealthcareProfessional hp : hps) {
                                System.out.println("  " + hp);
                            }
                        }
                        case "2" -> {
                            for (HealthcareProfessional hp : console.getProfessionals()) {
                                System.out.println("  " + hp);
                            }
                            System.out.println("Requested professional: "
                                    + console.setRequestedProfessional(ask("Professional id")));
                        }
                        case "3" -> console.enterReferralDetails(ask("Clinical reason"),
                                parsePriority(ask("Priority (URGENT, HIGH, ROUTINE)")));
                        case "4" -> submitReferral();
                        case "0" -> {
                            console.cancelReferral();
                            System.out.println("Referral cancelled; nothing was saved.");
                        }
                        default -> System.out.println("Invalid choice");
                    }
                } catch (DomainException | PersistenceException e) {
                    System.out.println("Error: " + e.getMessage());
                }
            }
        } catch (RuntimeException e) {
            console.cancelReferral();
            throw e;
        }
    }

    private void submitReferral() {
        try {
            System.out.println(console.submitReferral());
        } catch (ats.controller.ReferralWarning w) {
            System.out.println("Warning: " + w.getMessage());
            if (ask("Submit anyway (y/n)").equalsIgnoreCase("y")) {
                System.out.println(console.submitReferral(true));
            } else {
                console.cancelReferral();
                System.out.println("Referral cancelled; nothing was saved.");
            }
        }
    }


    // Record External Referral: staff copy a referral received from an external physician
    private void recordExternalReferral() {
        String patientId = findPatientId();
        String licence = ask("Licence number of the referring physician");
        HealthcareProfessional known = console.findExternalPhysician(licence);
        String first = "";
        String last = "";
        String address = "";
        if (known != null) {
            System.out.println("Known external physician: " + known);
        } else {
            first = ask("Physician first name");
            last = ask("Physician last name");
            address = ask("Practice address (Enter if not on the referral)");
        }
        for (MedicalSpecialty ms : console.getSpecialties()) {
            System.out.println("  " + ms.getName());
        }
        String specialty = ask("Requested specialty (Enter to skip)");
        String professional = ask("Requested professional id (Enter to skip)");
        String reason = ask("Clinical reason");
        Priority priority = parsePriority(ask("Priority (URGENT, HIGH, ROUTINE)"));
        LocalDate issued = parseDate(ask("Date issued (YYYY-MM-DD)"));
        System.out.println(console.recordExternalReferral(new Console.ExternalReferral(patientId, licence, first, last,
                address, specialty, professional, reason, priority, issued)));
    }


    // Confirm Pending Appointment: list, select, then confirm with a slot or reject
    private void pendingAppointments() {
        List<Appointment> pending = console.listPendingAppointments();
        if (pending.isEmpty()) {
            System.out.println("No pending appointment requests.");
            return;
        }
        System.out.println("Pending appointment requests:");
        for (int i = 0; i < pending.size(); i++) {
            System.out.println("  " + (i + 1) + ". " + pending.get(i).pendingDescription());
        }
        String which = ask("Request number (0 to go back)");
        if (which.equals("0")) {
            return;
        }
        int position = Integer.parseInt(which);
        System.out.println(console.selectPendingAppointment(position));
        if (pending.get(position - 1).hasReservedSlot()) {
            reservedRequestDecision();
            return;
        }
        try {
            String decision = ask("C = confirm with a time slot, R = reject, 0 = back").toUpperCase();
            if (decision.equals("R")) {
                if (ask("Reject this request; it becomes CANCELLED (y/n)").equalsIgnoreCase("y")) {
                    System.out.println(console.rejectPendingAppointment());
                } else {
                    console.cancelPendingSelection();
                }
                return;
            }
            if (!decision.equals("C")) {
                console.cancelPendingSelection();
                return;
            }
            for (TimeSlot ts : console.searchSlotsForPending()) {
                System.out.println("  " + ts);
            }
            while (true) {
                String slotId = ask("Slot id (or n to go back)");
                if (slotId.equalsIgnoreCase("n")) {
                    console.cancelPendingSelection();
                    return;
                }
                try {
                    System.out.println(console.selectSlotForPending(slotId));
                    break;
                } catch (DomainException e) {
                    System.out.println("Error: " + e.getMessage());
                }
            }
            if (ask("Confirm (y/n)").equalsIgnoreCase("y")) {
                System.out.println(console.confirmPendingAppointment());
            } else {
                console.cancelPendingSelection();
                System.out.println("Nothing was changed; the request is still pending.");
            }
        } catch (RuntimeException e) {
            console.cancelPendingSelection();
            throw e;
        }
    }


    // Confirm Pending Appointment for a request that reserved its slot (Task 11): no new search, the
    // reserved slot is confirmed as it is, or the request is rejected; Back leaves it pending and reserved
    private void reservedRequestDecision() {
        try {
            String decision = ask("C = confirm the reserved slot, R = reject, 0 = back (the request stays pending)")
                    .trim().toUpperCase();
            if (decision.equals("C")) {
                if (ask("Confirm the reserved slot (y/n)").equalsIgnoreCase("y")) {
                    System.out.println(console.confirmPendingAppointment());
                    return;
                }
            } else if (decision.equals("R")) {
                if (ask("Reject this request; it becomes CANCELLED and its slot is freed (y/n)").equalsIgnoreCase("y")) {
                    System.out.println(console.rejectPendingAppointment());
                    return;
                }
            }
            console.cancelPendingSelection();
            System.out.println("Nothing was changed; the request is still pending and its slot stays reserved.");
        } catch (RuntimeException e) {
            console.cancelPendingSelection();
            throw e;
        }
    }

    // Request Appointment (Task 11): a Patient account for itself (no patient id asked), administrative
    // staff for a patient they search first. The request is stored as REQUESTED with its slot reserved and
    // no appointment number; staff confirm or reject it with option 13.
    private void requestAppointment() {
        console.requireAppointmentRequestAccess();
        String patientId = console.requestsForOwnPatient() ? null : findPatientId();
        System.out.println("Appointment request for " + console.startAppointmentRequest(patientId));
        try {
            for (ServiceType st : console.getServiceTypes()) {
                System.out.println("  " + st);
            }
            String serviceId = ask("Service type id");
            LocalDate from = parseDate(ask("From date (YYYY-MM-DD)"));
            LocalDate to = parseDate(ask("To date (YYYY-MM-DD)"));
            List<TimeSlot> slots;
            try {
                slots = console.searchAppointmentRequestSlots(serviceId, from, to);
            } catch (DomainException e) {
                if (!e.getMessage().equals("no slots available")) {
                    throw e;
                }
                noSlotForRequest();
                return;
            }
            for (TimeSlot ts : slots) {
                System.out.println("  " + ts);
            }
            while (true) {
                String slotId = ask("Slot id (or n to cancel)");
                if (slotId.equalsIgnoreCase("n")) {
                    console.cancelAppointmentRequest();
                    System.out.println("Request cancelled; nothing was saved.");
                    return;
                }
                try {
                    System.out.println(console.selectAppointmentRequestSlot(slotId));
                    break;
                } catch (DomainException e) {
                    System.out.println("Error: " + e.getMessage());
                }
            }
            if (ask("Submit this request (y/n)").equalsIgnoreCase("y")) {
                System.out.println(console.submitAppointmentRequest());
            } else {
                console.cancelAppointmentRequest();
                System.out.println("Request cancelled; nothing was saved.");
            }
        } catch (RuntimeException e) {
            console.cancelAppointmentRequest();
            throw e;
        }
    }

    // no slot for the request: the waiting list only if the user explicitly chooses it
    private void noSlotForRequest() {
        System.out.println("No slots available for this service and dates.");
        String choice = ask("W = ask for a place on the waiting list, n = cancel the request");
        if (!choice.equalsIgnoreCase("W")) {
            console.cancelAppointmentRequest();
            System.out.println("Request cancelled; nothing was saved.");
            return;
        }
        String reason = ask("Reason");
        Priority priority = console.requestsForOwnPatient() ? Priority.ROUTINE
                : parsePriority(ask("Priority (URGENT, HIGH, ROUTINE)"));
        String professional = ask("Requested professional id (Enter for any)");
        WaitingListEntry w = console.addRequestToWaitingList(reason, priority, professional);
        System.out.println("Placed on the waiting list; no appointment was requested.\n  " + w.describe());
    }


    private void viewReferrals() {
        String patientId = findPatientId();
        List<ReferralView> referrals = console.getReferralsOf(patientId);
        System.out.println("Referrals of " + patientId + ":");
        for (ReferralView r : referrals) {
            System.out.println("  " + r.description());
            for (String a : r.appointments()) {
                System.out.println("      used by appointment " + a);
            }
        }
        if (referrals.isEmpty()) {
            System.out.println("  none");
        }
    }

    // Search Patient, then the patient id (asked only when several patients match)
    private String findPatientId() {
        List<Patient> found = console.searchPatients(ask("Search patient (RAMQ, birth date, phone or name)"));
        for (Patient p : found) {
            System.out.println("  " + p);
        }
        return found.size() == 1 ? found.get(0).getPatientId() : ask("Patient id");
    }

    private static Priority parsePriority(String text) {
        for (Priority p : Priority.values()) {
            if (p.name().equalsIgnoreCase(text.trim())) {
                return p;
            }
        }
        throw new DomainException("the priority must be URGENT, HIGH or ROUTINE");
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (java.time.format.DateTimeParseException e) {
            throw new DomainException("the date must look like 2026-11-30");
        }
    }

    private void viewConsultation() {
        System.out.println(console.viewConsultation(ask("Appointment number")));
    }


    // free text over several lines: an empty first line means none; otherwise end with a line "."
    private String askText(String prompt) {
        System.out.println(prompt + ": type the text (several lines allowed), end with a line containing only .");
        StringBuilder text = new StringBuilder();
        while (true) {
            System.out.print("> ");
            if (!in.hasNextLine()) {
                throw new EndOfInput();
            }
            String line = in.nextLine();
            if (line.trim().equals(".") || (text.length() == 0 && line.isBlank())) {
                break;
            }
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(line);
        }
        return text.toString();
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

            List<TimeSlot> slots;
            try {
                slots = console.specifyService(serviceId, from, to);
            } catch (DomainException e) {
                if (!e.getMessage().equals("no slots available")) {
                    throw e;
                }
                noSlotForBooking();
                return;
            }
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

    // ------------------------------------------------------------------ Phase 3c

    // UC1 7a: no slot for the service and dates: add the patient to the waiting list (CO20) or cancel
    private void noSlotForBooking() {
        System.out.println("No slots available for this service and dates.");
        String choice = ask("W = add the patient to the waiting list, n = cancel the booking");
        if (!choice.equalsIgnoreCase("W")) {
            console.cancelBooking();
            System.out.println("Booking cancelled.");
            return;
        }
        String reason = ask("Reason");
        Priority priority = parsePriority(ask("Priority (URGENT, HIGH, ROUTINE)"));
        String professional = ask("Requested professional id (Enter for any)");
        WaitingListEntry w = console.addToWaitingList(reason, priority, professional);
        System.out.println("Added to the waiting list; no appointment was saved.\n  " + w.describe());
    }

    // Cancel Appointment (CO29) or Reschedule Appointment, for one of a patient's active appointments
    private void changeAppointment() {
        String patientId = findPatientId();
        List<Appointment> appointments = console.getActiveAppointmentsOf(patientId);
        if (appointments.isEmpty()) {
            System.out.println("No requested, confirmed or arrived appointment for " + patientId + ".");
            return;
        }
        for (Appointment a : appointments) {
            System.out.println("  " + a.getAppointmentNumber() + "  " + a.getDate() + " " + a.getStartTime() + "-"
                    + a.getEndTime() + "  " + a.getServiceType().getName() + "  " + a.getProfessional().getFullName()
                    + "  " + a.getStatus());
        }
        String number = ask("Appointment number (0 to go back)");
        if (number.equals("0")) {
            return;
        }
        String choice = ask("C = cancel it, R = reschedule it, 0 = back").toUpperCase();
        if (choice.equals("C")) {
            if (ask("Cancel appointment " + number + " (y/n)").equalsIgnoreCase("y")) {
                Console.FreedSlot result = console.cancelAppointment(number);
                System.out.println("Appointment " + result.appointment().getAppointmentNumber() + " is CANCELLED.");
                showFreedSlot(result);
            }
        } else if (choice.equals("R")) {
            reschedule(number);
        }
    }

    private void reschedule(String number) {
        System.out.println(console.startReschedule(number));
        try {
            LocalDate from = parseDate(ask("New from date (YYYY-MM-DD)"));
            LocalDate to = parseDate(ask("New to date (YYYY-MM-DD)"));
            for (TimeSlot ts : console.searchRescheduleSlots(from, to)) {
                System.out.println("  " + ts);
            }
            while (true) {
                String slotId = ask("Slot id (or n to go back)");
                if (slotId.equalsIgnoreCase("n")) {
                    console.cancelReschedule();
                    System.out.println("Nothing was changed.");
                    return;
                }
                try {
                    System.out.println(console.selectRescheduleSlot(slotId));
                    break;
                } catch (DomainException e) {
                    System.out.println("Error: " + e.getMessage());
                }
            }
            if (!ask("Move the appointment (y/n)").equalsIgnoreCase("y")) {
                console.cancelReschedule();
                System.out.println("Nothing was changed.");
                return;
            }
            Console.FreedSlot result = console.confirmReschedule();
            System.out.println("Appointment rescheduled.\n  " + result.appointment().details());
            showFreedSlot(result);
        } catch (RuntimeException e) {
            console.cancelReschedule();
            throw e;
        }
    }

    // the slot freed by a cancellation or a reschedule, and who on the waiting list could take it
    private void showFreedSlot(Console.FreedSlot result) {
        if (result.freedSlot() == null) {
            System.out.println("No time slot was freed.");
            return;
        }
        System.out.println("Slot " + result.freedSlot().getId() + " is free again.");
        if (result.eligible().isEmpty()) {
            System.out.println("No waiting list patient is eligible for it.");
            return;
        }
        System.out.println("Eligible waiting list patients (by priority, then oldest request):");
        for (WaitingListEntry w : result.eligible()) {
            System.out.println("  " + w.describe());
        }
        if (ask("Offer the slot to entry " + result.eligible().get(0).getDbId() + " now (y/n)").equalsIgnoreCase("y")) {
            System.out.println(console.offerAppointment(result.eligible().get(0).getDbId(), result.freedSlot().getId()));
        }
    }

    // the waiting list: a patient account requests a placement for itself or sees its entries; staff
    // manage the list and the telephone offers (CO28, CO30-CO34)
    private void waitingList() {
        UserAccount u = console.getCurrentUser();
        if (u.role() == Role.PATIENT) {
            String own = u.getPerson() instanceof Patient p ? p.getPatientId() : "";
            String choice = ask("1 = request a placement, 2 = view my entries, 0 = back");
            if (choice.equals("1")) {
                requestPlacement(own, false);
            } else if (choice.equals("2")) {
                for (WaitingListEntry w : console.getWaitingListOf(own)) {
                    System.out.println("  " + w.describe());
                }
            }
            return;
        }
        System.out.println("  1. Request a waiting list placement");
        System.out.println("  2. View the waiting list");
        System.out.println("  3. Offer by phone a slot freed by a cancellation or reschedule (this session)");
        System.out.println("  4. Record a declined offer");
        System.out.println("  5. Record an unanswered offer");
        System.out.println("  6. Remove an entry");
        System.out.println("  7. Change an entry's priority");
        System.out.println("  0. Back");
        switch (ask("Waiting list choice")) {
            case "1" -> requestPlacement(findPatientId(), true);
            case "2" -> {
                List<WaitingListEntry> entries = console.getWaitingList(ask("Include closed entries (y/n)").equalsIgnoreCase("y"));
                if (entries.isEmpty()) {
                    System.out.println("  The waiting list is empty.");
                }
                for (WaitingListEntry w : entries) {
                    System.out.println("  " + w.describe());
                }
            }
            case "3" -> offerSlot();
            case "4" -> System.out.println(console.declineOffer(entryId()));
            case "5" -> System.out.println(console.recordOfferNotAnswered(entryId()));
            case "6" -> System.out.println(console.removeFromWaitingList(entryId()));
            case "7" -> {
                long id = entryId();
                System.out.println(console.updateWaitingListPriority(id, parsePriority(ask("New priority (URGENT, HIGH, ROUTINE)"))));
            }
            default -> { }
        }
    }

    private void requestPlacement(String patientId, boolean staff) {
        for (HealthcareProfessional hp : console.getProfessionals()) {
            System.out.println("  " + hp);
        }
        String professional = ask("Requested professional id (Enter to skip)");
        String specialty = ask("Requested specialty (Enter to skip)");
        String service = ask("Requested service type id (Enter to skip)");
        String from = ask("From date YYYY-MM-DD (Enter to skip)");
        String to = from.isEmpty() ? "" : ask("To date YYYY-MM-DD");
        String reason = ask("Reason");
        Priority priority = staff ? parsePriority(ask("Priority (URGENT, HIGH, ROUTINE)")) : null;
        WaitingListEntry w = console.requestWaitingListPlacement(patientId, professional, specialty, service,
                from.isEmpty() ? null : parseDate(from), to.isEmpty() ? null : parseDate(to), reason, priority);
        System.out.println("Added to the waiting list:\n  " + w.describe());
    }

    // CO30: only a slot freed by a cancellation or a reschedule in this session can be offered
    private void offerSlot() {
        List<TimeSlot> freed = console.getFreedSlots();
        if (freed.isEmpty()) {
            System.out.println("No slot was freed by a cancellation or a reschedule in this session (option 15).");
            return;
        }
        System.out.println("Slots freed in this session:");
        for (TimeSlot ts : freed) {
            System.out.println("  " + ts + (ts.getOffer() == null ? "" : "  [offered to entry " + ts.getOffer().getDbId() + "]"));
        }
        String slotId = ask("Freed slot id");
        if (!console.isFreedInThisSession(slotId)) {
            System.out.println("Slot " + slotId.trim() + " was not freed by a cancellation or a reschedule in this session; "
                    + "it cannot be offered (CO30).");
            return;
        }
        List<WaitingListEntry> eligible = console.getEligibleEntries(slotId);
        if (eligible.isEmpty()) {
            System.out.println("No waiting list patient is eligible for slot " + slotId + ".");
            return;
        }
        java.util.Set<Long> unanswered = console.getUnansweredEntries(slotId);
        Long first = null;
        System.out.println("Eligible waiting list patients (by priority, then oldest request):");
        for (WaitingListEntry w : eligible) {
            boolean skipped = unanswered.contains(w.getDbId());
            if (!skipped && first == null) {
                first = w.getDbId();
            }
            System.out.println("  " + w.describe() + (skipped ? "\n      (did not answer an offer of this slot)" : ""));
        }
        if (first == null) {
            System.out.println("Every eligible patient was already called for this slot.");
            return;
        }
        String chosen = ask("Entry to offer the slot to (Enter for " + first + ")");
        long id = chosen.isEmpty() ? first : parseEntryId(chosen);
        System.out.println(console.offerAppointment(id, slotId));
    }

    // iCal export (staff): one selection, an optional start date, the file; asks before replacing a file
    private void exportCalendar() {
        System.out.println("Export appointments to iCalendar");
        System.out.println("  1. By healthcare professional");
        System.out.println("  2. By patient");
        System.out.println("  3. By referral type");
        System.out.println("  0. Cancel");
        CalendarExportSelection selection;
        switch (ask("Export choice")) {
            case "1" -> {
                for (HealthcareProfessional hp : console.getProfessionals()) {
                    System.out.println("  " + hp);
                }
                selection = CalendarExportSelection.byProfessional(ask("Professional id"));
            }
            case "2" -> selection = CalendarExportSelection.byPatient(ask("Patient id (for example PT1)"));
            case "3" -> selection = CalendarExportSelection.byReferralType(ReferralType.parse(ask(
                    "Referral type (INTERNAL = issued by a clinic professional, EXTERNAL = from an external physician)")));
            default -> {
                System.out.println("Nothing was exported.");
                return;
            }
        }
        String date = ask("Start date YYYY-MM-DD (Enter for today, " + SystemDate.today() + ")");
        LocalDate from = date.isEmpty() ? null : parseDate(date);
        String path = ask("Output file (Enter for " + Console.DEFAULT_CALENDAR_FILE + ")");
        boolean overwrite = false;
        if (console.calendarFileExists(path)) {
            if (!ask("The file " + (path.isEmpty() ? Console.DEFAULT_CALENDAR_FILE : path) + " exists. Replace it (y/n)")
                    .equalsIgnoreCase("y")) {
                System.out.println("Nothing was exported; the existing file was kept.");
                return;
            }
            overwrite = true;
        }
        Console.CalendarExport result = console.exportCalendar(selection, from, path, overwrite);
        if (result.exported() == 0) {
            System.out.println("No booked appointment matches " + result.selection() + " from " + result.fromDate()
                    + "; the calendar has no event.");
        } else {
            System.out.println("Exported " + result.exported() + " appointment" + (result.exported() == 1 ? "" : "s")
                    + " for " + result.selection() + " from " + result.fromDate() + ".");
        }
        System.out.println("Calendar file: " + result.file());
    }

    private long entryId() {
        return parseEntryId(ask("Waiting list entry number"));
    }

    private static long parseEntryId(String text) {
        try {
            return Long.parseLong(text.trim().replace("#", ""));
        } catch (NumberFormatException e) {
            throw new DomainException("a waiting list entry number is a whole number, for example 3");
        }
    }

    // resources (CO35) and service requirements (CO36): staff view them; the clinic administrator changes them
    private void resources() {
        System.out.println("  1. View resources and service requirements");
        System.out.println("  2. Add a resource (clinic administrator)");
        System.out.println("  3. Define a service resource requirement (clinic administrator)");
        System.out.println("  0. Back");
        switch (ask("Resources choice")) {
            case "1" -> showResources();
            case "2" -> {
                String name = ask("Resource name");
                ResourceType type = parseResourceType(ask("Type (ROOM, EQUIPMENT, HUMAN_ROLE)"));
                int quantity = parseCount(ask("Quantity available at the same time"));
                String location = type == ResourceType.HUMAN_ROLE ? "" : ask("Clinic location (Enter for none)");
                Resource r = console.addResource(name, type, quantity, location);
                System.out.println("Resource added: " + describe(r));
            }
            case "3" -> {
                for (ServiceType st : console.getServiceTypes()) {
                    System.out.println("  " + st);
                }
                String service = ask("Service type id");
                for (Resource r : console.getResources()) {
                    System.out.println("  " + describe(r));
                }
                String resource = ask("Resource name");
                System.out.println(console.defineResourceRequirement(service, resource, parseCount(ask("Quantity needed"))));
            }
            default -> { }
        }
    }

    private void showResources() {
        List<Resource> all = console.getResources();
        if (all.isEmpty()) {
            System.out.println("  No resources yet.");
        }
        for (Resource r : all) {
            System.out.println("  " + describe(r));
        }
        for (ServiceType st : console.getServiceTypes()) {
            StringBuilder s = new StringBuilder("  " + st.getId() + " " + st.getName() + " needs: ");
            if (st.getRequirements().isEmpty()) {
                s.append("nothing");
            }
            for (ResourceRequirement rr : st.getRequirements()) {
                s.append(rr.getQuantityNeeded()).append(" x ").append(rr.getResource().getName()).append("  ");
            }
            System.out.println(s.toString().stripTrailing());
        }
    }

    private static String describe(Resource r) {
        return r.getName() + "  " + r.getType() + " x" + r.getQuantity()
                + (r.getLocation() == null ? "" : " at " + r.getLocation().getName());
    }

    private static ResourceType parseResourceType(String text) {
        String t = text.trim().toUpperCase().replace(' ', '_');
        for (ResourceType type : ResourceType.values()) {
            if (type.name().equals(t)) {
                return type;
            }
        }
        throw new DomainException("the type must be ROOM, EQUIPMENT or HUMAN_ROLE");
    }

    private static int parseCount(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            throw new DomainException("give a whole number, for example 2");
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