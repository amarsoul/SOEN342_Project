package ats.controller;
import ats.domain.*;
import ats.persistence.DataLoader;
import ats.persistence.Database;
import ats.persistence.Mappers;
import ats.persistence.PersistenceException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

// this is the controller of the system, each public method is a system operation.
// Iteration III: every operation that changes stored data runs in ONE database transaction
// (Database.inTransaction: BEGIN IMMEDIATE ... COMMIT). Business rules are still checked by the
// domain objects first. If the transaction fails, the database is rolled back and the registries
// are reloaded from it, so memory and database agree again (ARCHITECTURE-PROPOSAL.md section 7).
// Unfinished workflows (a booking before CO5, an availability before CO24) stay in memory only (D-19).
// Phase 3a: the current user can be changed (demo account selector, no password, D-08) and every
// operation checks the user's role here, whatever the menu shows. Clinical information (CO7-CO13) is
// only for the healthcare professional the appointment is scheduled with.
public class Console {

    private final Database db;
    private final Mappers mappers;
    private final DataLoader loader;
    private String username;

    private Registries reg;
    private UserAccount currentUser;
    private Appointment currentAppointment;
    private Availability currentAvailability;
    // ids of the slots proposed by the last specifyService of the current booking (CO3 -> CO4)
    private final Set<String> proposedSlots = new HashSet<>();
    // Register Patient Arrival: the patient whose appointments of today were listed
    private Patient arrivalPatient;
    // UC2: the consultation underway in this session (stored in the database since CO7)
    private Consultation currentConsultation;
    private boolean broken = false;

    public Console(Database db, Registries registries, UserAccount currentUser) {
        this.db = db;
        this.mappers = new Mappers(db);
        this.loader = new DataLoader(db);
        this.reg = registries;
        this.currentUser = currentUser;
        this.username = currentUser.getUsername();
    }

    // loads the registries from the database and works as the user with this username
    public static Console open(Database db, String username) {
        Registries registries = new DataLoader(db).load();
        return new Console(db, registries, findUser(registries, username));
    }

    private static UserAccount findUser(Registries registries, String username) {
        UserAccount u = registries.users().find(username);
        if (u == null) {
            throw new PersistenceException("the database has no user account " + username);
        }
        return u;
    }


    // what specifyAvailability return
    public record Preview(List<SlotPeriod> periods, List<SlotPeriod> overlapping) {}

    // what importAvailability return
    public record ImportReport(int imported, List<String> rejected) {}



    // --------- UC1 book an appointment ------------

    // CO1
    public List<Patient> searchPatients(String criteria){
        requireStaffOrProfessional("search patients");
        List<Patient> matches = reg.patients().search(criteria);
        log("search patients", "Patient", null);

        if (matches.isEmpty()) {
            throw new DomainException("no patient found");
        }
        return matches;
    }


    // CO2
    public String startNewBooking(String patientId) {
        requireAdministrative("book appointments");
        Patient p = reg.patients().find(patientId);
        if (p == null) {
            throw new DomainException("no patient with id " + patientId);
        }

        cancelBooking();   // an earlier unfinished booking must not keep its slot
        currentAppointment = reg.appointments().makeAppointment(p, currentUser);
        return p.getSummary();
    }



    // CO3, return the bookable slots
    public List<TimeSlot> specifyService(String serviceTypeId, LocalDate fromDate, LocalDate toDate) {
        Appointment booking = requireBooking();
        proposedSlots.clear();   // a new request replaces the earlier proposals
        ServiceType st = reg.serviceTypes().find(serviceTypeId);
        if (st == null) {
            throw new DomainException("no service type with id " + serviceTypeId);
        }
        if (fromDate.isAfter(toDate)) {
            throw new DomainException("the from date is after the to date");
        }

        booking.releaseSlot();   // a slot chosen for the earlier request is not kept
        booking.setServiceType(st);
        booking.setPreferredTimeFrame(fromDate, toDate);

        List<TimeSlot> slots = new ArrayList<>();
        for (HealthcareProfessional hp : st.getProviders()){
            slots.addAll(hp.getBookableSlots(fromDate, toDate, st, booking));
        }
        slots.sort(TimeSlots.BY_DATE_AND_TIME);

        if (slots.isEmpty()) {
            throw new DomainException("no slots available");
        }
        for (TimeSlot ts : slots) {
            proposedSlots.add(key(ts.getId()));
        }
        return slots;
    }

   // CO4, return the appointment details.
   // The slot must be one of those proposed by specifyService for the requested dates; it is then
   // checked again (still free, provided by the professional, referral, offer, resources).
    public String selectTimeSlot(String slotId) {
        Appointment booking = requireBooking();
        if (booking.getServiceType() == null) {
            throw new DomainException("specify the service and dates first");
        }
        TimeSlot ts = reg.timeSlots().find(slotId);
        if (ts == null) {
            throw new DomainException("no time slot with id " + slotId);
        }
        if (!proposedSlots.contains(key(ts.getId()))) {
            throw new DomainException("slot " + ts.getId() + " is not in the proposed list for "
                    + booking.getPreferredTimeFrame());
        }

        if (!booking.selectSlot(ts)) {
            throw new DomainException(booking.rejectionReason(ts));
        }
        return booking.details();
    }


    // CO5, returns the appointment number. The appointment exists in the database (and is
    // reported) only after COMMIT.
    public String confirmAppointment() {
        Appointment a = requireBooking();
        TimeSlot ts = a.getTimeSlot();
        if (ts == null) {
            throw new DomainException("select a time slot first");
        }
        WaitingListEntry offer = ts.getOffer();
        Referral referral = a.getReferral();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "book appointment", "Appointment", a.getPatient());

        String number = persist(() -> db.inTransaction(c -> {
            recheckBooking(a, ts);
            String n = reg.appointments().nextAppointmentNumber();
            a.confirm(n);
            mappers.appointments.insert(a);
            if (referral != null && !mappers.referrals.markScheduled(referral)) {
                throw new DomainException("referral " + referral.getReferralNumber() + " is no longer valid");
            }
            if (offer != null && offer.concerns(a.getPatient())) {
                mappers.waitingList.markScheduled(offer, a);
            }
            mappers.activityLog.insert(entry);
            return n;
        }));

        reg.activityLog().add(entry);
        currentAppointment = null;
        proposedSlots.clear();
        return number;
    }

    // CO5 step 2 (T1): the in-memory hold protects only this program; check the stored state too
    private void recheckBooking(Appointment a, TimeSlot ts) {
        if (!mappers.timeSlots.exists(ts) || mappers.appointments.isSlotOccupied(ts)
                || mappers.waitingList.isOfferedToAnotherPatient(ts, a.getPatient())) {
            throw new DomainException("slot no longer available");
        }
        for (ResourceRequirement rr : a.getServiceType().getRequirements()) {
            Resource r = rr.getResource();
            if (mappers.appointments.quantityInUse(r, ts) + rr.getQuantityNeeded() > mappers.appointments.quantity(r)) {
                throw new DomainException("slot no longer available (" + r.getName() + " is fully used at that time)");
            }
        }
    }


    // CO6, nothing is saved and slot is released
    public void cancelBooking(){
        proposedSlots.clear();
        if (currentAppointment == null) {
            return;
        }
        currentAppointment.releaseSlot();
        reg.appointments().remove(currentAppointment);
        currentAppointment = null;
    }



    // ---------UC4 search availabilty ----------------

    // CO21
    public List<TimeSlot> searchAvailability(AvailabilityCriteria criteria, LocalDate fromDate, LocalDate toDate) {
        requireStaffOrProfessional("search availability");
        if (criteria.isEmpty()) {
            throw new DomainException("give at least a service type, a specialty or a professional");
        }
        if (fromDate.isAfter(toDate)) {
            throw new DomainException("the from date is after the to date");
        }

        List<TimeSlot> slots = new ArrayList<>();
        for (HealthcareProfessional hp : reg.professionals().findMatching(criteria)) {
            slots.addAll(hp.getBookableSlots(fromDate, toDate, criteria.serviceType(), null));
        }
        slots.sort(TimeSlots.BY_DATE_AND_TIME);

        if (slots.isEmpty()) {
            throw new DomainException("no slots available");
        }
        return slots;
    }



    // ------------------- UC5 make availability ------------

    // CO22
    public HealthcareProfessional startAvailability(String professionalId) {
        requireAdministrative("make availability");
        HealthcareProfessional hp = reg.professionals().find(professionalId);
        if (hp == null) {
            throw new DomainException("no professional with id " + professionalId);
        }

        currentAvailability = hp.createAvailability();
        return hp;
    }


   // CO23, return a preview of the slots
    public Preview specifyAvailability(String locationName, LocalDate fromDate, LocalDate toDate, Repetition repetition,
                                       Set<DayOfWeek> days, Integer dayOfMonth, LocalTime startTime,
                                       LocalTime endTime, int duration) {
        Availability av = requireAvailability();
        ClinicLocation cl = reg.locations().find(locationName);
        if (cl == null) {
            throw new DomainException("no clinic location named " + locationName);
        }

        av.specify(cl, fromDate, toDate, repetition, days, dayOfMonth, startTime, endTime, duration);
        return new Preview(av.computeSlotPeriods(), av.findOverlappingPeriods());
    }


    // CO24, return how many slots were created. The availability, its days, its slots and the log
    // entry are stored together or not at all (T8).
    public int confirmAvailability(){
        Availability av = requireAvailability();
        if (!av.isSpecified()) {
            throw new DomainException("specify the availability first");
        }
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "make availability", "Availability", null);

        List<TimeSlot> created = persist(() -> db.inTransaction(c -> {
            List<TimeSlot> made = av.confirm(reg.timeSlots());   // overlapping periods are skipped
            mappers.availabilities.insert(av);
            for (TimeSlot ts : made) {
                mappers.timeSlots.insert(ts);
            }
            mappers.activityLog.insert(entry);
            return made;
        }));

        for (TimeSlot ts : created) {
            reg.timeSlots().add(ts);
        }
        reg.activityLog().add(entry);
        currentAvailability = null;
        return created.size();
    }

    // CO25, nothing is saved
    public void cancelAvailability() {
        currentAvailability = null;
    }



    // -----------------------import and export csv --------------------

    private static final String[] COLUMNS = {"First Name", "Last Name", "Title", "Specialty", "Date", "Start", "End"};

    // CO26, each valid row become a time slot, bad rows are rejected.
    // T7: the file and its columns are checked before anything changes; then one transaction for
    // the file and one savepoint per row, so a rejected row leaves nothing behind, in the database
    // or in memory (objects are added to the registries only after their row is saved).
    public ImportReport importAvailability(String filePath) {
        requireAdministrative("import availability");
        CsvFile csv = CsvFile.read(filePath);

        for (String column : COLUMNS) {
            if (!csv.hasColumn(column)) {
                throw new DomainException("missing column " + column);
            }
        }

        List<String> rejected = new ArrayList<>();
        List<RowPlan> saved = new ArrayList<>();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "import availability", "TimeSlot", null);

        persist(() -> db.inTransaction(c -> {
            for (int i = 0; i < csv.rowCount(); i++){
                try {
                    RowPlan row = planRow(csv, i);
                    db.runInSavepoint("csv_row", sp -> saveRow(row));
                    publishRow(row);
                    saved.add(row);
                } catch (DomainException | PersistenceException e) {
                    rejected.add("row " + csv.lineNumber(i) + ": " + e.getMessage());
                } catch (DateTimeParseException e) {
                    rejected.add("row " + csv.lineNumber(i) + ": invalid date or time");
                }
            }
            mappers.activityLog.insert(entry);
            return null;
        }));

        reg.activityLog().add(entry);
        return new ImportReport(saved.size(), rejected);
    }

    // what one valid CSV row will create; new objects are not registered yet
    private record RowPlan(HealthcareProfessional hp, boolean newHp, MedicalSpecialty ms, boolean newMs,
                           ClinicLocation cl, boolean newCl, TimeSlot slot, List<ServiceType> newProviderOf) {}

    // validates the whole row before anything is created (D-14)
    private RowPlan planRow(CsvFile csv, int i) {
        if (csv.hasColumn("Status")) {
            String status = statusOf(csv, i);
            if (status.equalsIgnoreCase("Booked")) {
                throw new DomainException("booked slot not imported (there is no appointment to attach it to)");
            }
            if (!status.isEmpty() && !status.equalsIgnoreCase("Available")) {
                throw new DomainException("unknown status " + status);
            }
        }
        String first = csv.get(i, "First Name");
        String last = csv.get(i, "Last Name");
        String title = csv.get(i, "Title");
        String specialtyName = csv.get(i, "Specialty");
        LocalDate date = LocalDate.parse(csv.get(i, "Date"));
        LocalTime start = LocalTime.parse(csv.get(i, "Start"));
        LocalTime end = LocalTime.parse(csv.get(i, "End"));

        if (!start.isBefore(end)) {
            throw new DomainException("start is not before end");
        }

        SlotPeriod period = new SlotPeriod(date, start, end);
        HealthcareProfessional existing = reg.professionals().findByName(first, last);
        if (existing != null && existing.overlapsExistingSlot(period)) {
            throw new DomainException("overlaps an existing slot of " + first + " " + last);
        }

        ClinicLocation cl;
        boolean newCl = false;
        if (csv.hasColumn("Location")) {
            String name = csv.get(i, "Location");
            cl = reg.locations().find(name);
            if (cl == null) {
                cl = new ClinicLocation(name.trim(), null, null);
                newCl = true;
            }
        } else {
            cl = reg.locations().getOnly();
        }
        if (cl == null) {
            throw new DomainException("no location for this row");
        }

        // row is valid: find the professional and specialty, or prepare new ones
        MedicalSpecialty ms = reg.specialties().find(specialtyName);
        boolean newMs = ms == null;
        if (newMs) {
            ms = new MedicalSpecialty(null, specialtyName.trim());
        }
        HealthcareProfessional hp = existing;
        boolean newHp = hp == null;
        if (newHp) {
            hp = reg.professionals().newProfessional(first, last, title);
        }
        List<ServiceType> providerOf = new ArrayList<>();
        for (ServiceType st : reg.serviceTypes().getAll()) {
            if (st.getSpecialty() == ms && !st.getProviders().contains(hp)) {
                providerOf.add(st);
            }
        }
        TimeSlot ts = new TimeSlot(reg.timeSlots().peekNextId(), date, start, end, hp, cl, null);
        return new RowPlan(hp, newHp, ms, newMs, cl, newCl, ts, providerOf);
    }

    // the Status column of an exported file; an empty value counts as Available
    private static String statusOf(CsvFile csv, int i) {
        try {
            return csv.get(i, "Status");
        } catch (DomainException blank) {
            return "";
        }
    }

    // the database part of one row (inside its savepoint)
    private void saveRow(RowPlan row) {
        HealthcareProfessional hp = row.hp();
        if (row.newCl()) {
            mappers.locations.insert(row.cl());
        }
        if (row.newMs()) {
            mappers.specialties.insert(row.ms());
        }
        if (row.newHp()) {
            hp.addSpecialty(row.ms());   // hp is not registered yet: nothing else sees it
            hp.addLocation(row.cl());
            mappers.professionals.insert(hp);
        } else {
            if (!hp.specializesIn(row.ms())) {
                mappers.professionals.addSpecialty(hp, row.ms(), hp.getSpecialties().size());
            }
            if (!hp.practisesAt(row.cl())) {
                mappers.professionals.addLocation(hp, row.cl());
            }
        }
        for (ServiceType st : row.newProviderOf()) {
            mappers.serviceTypes.addProvider(st, hp);
        }
        mappers.timeSlots.insert(row.slot());
    }

    // the row is saved: now the registries and links can see it
    private void publishRow(RowPlan row) {
        HealthcareProfessional hp = row.hp();
        if (row.newCl()) {
            reg.locations().register(row.cl());
        }
        if (row.newMs()) {
            reg.specialties().register(row.ms());
        }
        if (row.newHp()) {
            reg.professionals().register(hp);
        } else {
            hp.addSpecialty(row.ms());
            hp.addLocation(row.cl());
        }
        for (ServiceType st : row.newProviderOf()) {
            st.addProvider(hp);
        }
        hp.addTimeSlot(row.slot());
        reg.timeSlots().add(row.slot());
    }



   // CO27, return the number of rows written. The file is written first; the log entry only after.
    public int exportAvailability(String filePath) {
        requireAdministrative("export availability");
        List<String> lines = new ArrayList<>();
        lines.add("First Name,Last Name,Title,Specialty,Date,Start,End,Location,Status");

        List<TimeSlot> all = reg.timeSlots().getAll();
        for (TimeSlot ts : all){
            HealthcareProfessional hp = ts.getProfessional();
            MedicalSpecialty ms = hp.getMainSpecialty();
            String specialty = "";
            if (ms != null) {
                specialty = ms.getName();
            }
            String status = "Booked";
            if (ts.isAvailable()) {
                status = "Available";
            }

            lines.add(CsvFile.field(hp.getFirstName()) + "," + CsvFile.field(hp.getLastName()) + ","
                    + CsvFile.field(hp.getProfession()) + "," + CsvFile.field(specialty) + ","
                    + ts.getDate() + "," + ts.getStartTime() + "," + ts.getEndTime() + ","
                    + CsvFile.field(ts.getLocation().getName()) + "," + status);
        }

        CsvFile.write(filePath, lines);
        log("export availability", "TimeSlot", null);
        return all.size();
    }



    // ------------- users (D-08): demo account selector, not authentication -------------

    // works as another existing account from now on; unfinished workflows of the previous user are
    // dropped (nothing unfinished is stored). There is no password: this only selects an account.
    public UserAccount switchUser(String newUsername) {
        checkUsable();
        UserAccount u = newUsername == null || newUsername.isBlank() ? null : reg.users().find(newUsername);
        if (u == null) {
            throw new DomainException("no user account " + (newUsername == null ? "" : newUsername.trim()));
        }
        clearWorkflows();
        currentUser = u;
        username = u.getUsername();
        return u;
    }

    // an administrator gives an imported professional an account (no second person is created)
    public UserAccount createProfessionalAccount(String professionalId, String newUsername) {
        requireAdministrative("create user accounts");
        HealthcareProfessional hp = reg.professionals().find(professionalId);
        if (hp == null) {
            throw new DomainException("no professional with id " + professionalId);
        }
        for (UserAccount u : reg.users().getAll()) {
            if (u.getPerson() == hp) {
                throw new DomainException(hp.getId() + " already has the account " + u.getUsername());
            }
        }
        String name = newUsername == null ? "" : newUsername.trim();
        if (!name.matches("[A-Za-z0-9._-]{3,30}")) {
            throw new DomainException("a username has 3 to 30 letters, digits, '.', '_' or '-'");
        }
        if (reg.users().find(name) != null) {
            throw new DomainException("the username " + name + " is already used");
        }
        UserAccount account = new UserAccount(name, Role.HEALTHCARE_PROFESSIONAL.accountRole(), hp);
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "create user account", "UserAccount", null);
        persist(() -> db.inTransaction(c -> {
            mappers.users.insert(account);
            mappers.activityLog.insert(entry);
            return null;
        }));
        reg.users().register(account);
        reg.activityLog().add(entry);
        return account;
    }

    public List<UserAccount> getUserAccounts() {
        return reg.users().getAll();
    }



    // ------------- Register Patient Arrival (Administrative Staff) -------------

    // after Search Patient: the patient's appointments of today (step 2 of the use case)
    public List<Appointment> findTodaysAppointments(String patientId) {
        requireAdministrative("register arrivals");
        arrivalPatient = null;
        Patient p = reg.patients().find(patientId);
        if (p == null) {
            throw new DomainException("no patient with id " + patientId);
        }
        List<Appointment> today = reg.appointments().findFor(p, SystemDate.today());
        if (today.isEmpty()) {
            throw new DomainException(p.getPatientId() + " has no appointment today (" + SystemDate.today() + ")");
        }
        arrivalPatient = p;
        return today;
    }

    // the selected appointment of the listed patient becomes Arrived, with the arrival time;
    // the status, the time and the log entry are stored together (one transaction)
    public String registerArrival(String appointmentNumber) {
        requireAdministrative("register arrivals");
        Patient p = arrivalPatient;
        if (p == null) {
            throw new DomainException("search the patient and list today's appointments first");
        }
        Appointment a = reg.appointments().find(appointmentNumber);
        if (a == null) {
            throw new DomainException("no appointment " + appointmentNumber);
        }
        if (a.getPatient() != p) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is not an appointment of "
                    + p.getPatientId());
        }
        String problem = a.arrivalProblem(SystemDate.today());
        if (problem != null) {
            throw new DomainException(problem);
        }
        LocalDateTime now = SystemDate.now();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "register arrival", "Appointment", p);
        persist(() -> db.inTransaction(c -> {
            if (!mappers.appointments.markArrived(a, now)) {
                throw new DomainException("appointment " + a.getAppointmentNumber() + " is no longer CONFIRMED");
            }
            mappers.activityLog.insert(entry);
            return null;
        }));
        a.arrive(now);
        reg.activityLog().add(entry);
        arrivalPatient = null;
        return "Arrival registered for " + a.getAppointmentNumber() + " at " + now.toLocalTime();
    }



    // ------------- UC2 record consultation (Healthcare Professional) -------------

    // CO7: authorization first (else "access denied" is logged and nothing is shown), then today and
    // arrival. A consultation already underway (for example after a restart) is resumed, never duplicated.
    public String startConsultation(String appointmentNumber) {
        checkUsable();
        Appointment a = authorizedAppointment(appointmentNumber);
        if (!SystemDate.today().equals(a.getDate())) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is not scheduled for today ("
                    + SystemDate.today() + ")");
        }
        Consultation existing = a.getConsultation();
        if (existing != null && !existing.isUnderway()) {
            throw new DomainException("the consultation for appointment " + a.getAppointmentNumber()
                    + " is already completed");
        }
        if (existing == null && a.getStatus() != AppointmentStatus.ARRIVED) {
            if (a.getStatus() == AppointmentStatus.CONFIRMED) {
                throw new DomainException("the patient has not arrived yet (appointment " + a.getAppointmentNumber()
                        + " is CONFIRMED); register the arrival first");
            }
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is " + a.getStatus());
        }
        Patient p = a.getPatient();
        ClinicalRecord record = p.getClinicalRecord();
        if (record == null) {
            throw new DomainException(p.getPatientId() + " has no clinical record");
        }
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "open clinical record", "ClinicalRecord", p);

        Consultation c;
        if (existing != null) {
            c = existing;
            persist(() -> db.inTransaction(tx -> {
                if (!mappers.consultations.isUnderway(existing)) {
                    throw new DomainException("the consultation for appointment " + a.getAppointmentNumber()
                            + " was completed in another session");
                }
                mappers.activityLog.insert(entry);
                return null;
            }));
        } else {
            c = record.newConsultation(a, SystemDate.today(), SystemDate.time().truncatedTo(ChronoUnit.MINUTES));
            persist(() -> db.inTransaction(tx -> {
                if (mappers.consultations.existsFor(a)) {
                    throw new DomainException("a consultation for appointment " + a.getAppointmentNumber()
                            + " was started in another session; start it again to resume it");
                }
                mappers.consultations.insert(c);
                mappers.activityLog.insert(entry);
                return null;
            }));
            record.add(c);
        }
        reg.activityLog().add(entry);
        currentConsultation = c;
        return clinicalSummary(c);
    }

    // CO8: the observations replace the earlier ones
    public void recordObservations(String observations) {
        Consultation c = requireConsultation();
        if (observations == null || observations.isBlank()) {
            throw new DomainException("the observations are empty");
        }
        String text = observations.strip();
        persist(() -> db.inTransaction(tx -> {
            if (!mappers.consultations.updateObservations(c, text)) {
                throw notUnderway(c);
            }
            return null;
        }));
        c.setObservations(text);
    }

    // CO9: a diagnosis (code and description); it joins the consultation only once it is stored
    public Diagnosis addDiagnosis(String code, String description) {
        Consultation c = requireConsultation();
        Diagnosis d = c.newDiagnosis(code, description);
        persist(() -> db.inTransaction(tx -> {
            if (!mappers.consultations.isUnderway(c)) {
                throw notUnderway(c);
            }
            mappers.diagnoses.insert(d);
            return null;
        }));
        c.addDiagnosis(d);
        return d;
    }

    // CO10: both fields are optional; a blank one keeps its earlier value, at least one is needed
    public void recordRecommendations(String treatment, String followUp) {
        Consultation c = requireConsultation();
        boolean noTreatment = treatment == null || treatment.isBlank();
        boolean noFollowUp = followUp == null || followUp.isBlank();
        if (noTreatment && noFollowUp) {
            throw new DomainException("give a treatment recommendation or a follow-up requirement");
        }
        // a blank field is sent as NULL: the database keeps its stored value, which another program may
        // have changed since this one loaded the consultation
        String t = noTreatment ? null : treatment.strip();
        String f = noFollowUp ? null : followUp.strip();
        String[] stored = persist(() -> db.inTransaction(tx -> {
            if (!mappers.consultations.updateRecommendations(c, t, f)) {
                throw notUnderway(c);
            }
            return mappers.consultations.findRecommendations(c);
        }));
        c.syncRecommendations(stored[0], stored[1]);
    }

    // CO12: a follow-up appointment with status Requested, linked to the consultation. It has no slot,
    // no professional and no number; staff confirm it later (Confirm Pending Appointment, not in this phase).
    // preferredTimeFrame: "YYYY-MM-DD to YYYY-MM-DD"; at least one provider must have a free slot in it.
    public Appointment requestFollowUp(String serviceTypeId, String preferredTimeFrame) {
        Consultation c = requireConsultation();
        ServiceType st = reg.serviceTypes().find(serviceTypeId);
        if (st == null) {
            throw new DomainException("no service type with id " + serviceTypeId);
        }
        LocalDate[] range = parseTimeFrame(preferredTimeFrame);
        LocalDate from = range[0].isBefore(SystemDate.today()) ? SystemDate.today() : range[0];
        boolean available = false;
        for (HealthcareProfessional hp : st.getProviders()) {
            if (!hp.getBookableSlots(from, range[1], st, null).isEmpty()) {
                available = true;
                break;
            }
        }
        if (!available) {
            throw new DomainException("no availability for " + st.getName() + " from " + range[0] + " to " + range[1]
                    + "; give another time frame");
        }
        Appointment fa = Appointment.followUp(c.getPatient(), currentUser, st, range[0] + " to " + range[1], c);
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "request follow-up appointment",
                "Appointment", c.getPatient());
        persist(() -> db.inTransaction(tx -> {
            if (!mappers.consultations.isUnderway(c)) {
                throw notUnderway(c);
            }
            mappers.appointments.insert(fa);
            mappers.activityLog.insert(entry);
            return null;
        }));
        reg.appointments().register(fa);
        c.addFollowUp(fa);
        reg.activityLog().add(entry);
        return fa;
    }

    // CO13 with the Iteration III additional notes (D-04): at least one clinical entry (G); the end
    // time, the Completed status, the notes and the log entry are stored together or not at all
    public String endConsultation(String additionalNotes) {
        Consultation c = requireConsultation();
        c.checkCanEnd();
        Appointment a = c.getAppointment();
        if (a.getStatus() != AppointmentStatus.ARRIVED) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is " + a.getStatus());
        }
        LocalTime end = c.endTimeFor(SystemDate.time().truncatedTo(ChronoUnit.MINUTES));
        String notes = additionalNotes == null || additionalNotes.isBlank() ? null : additionalNotes.strip();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "record consultation", "Consultation",
                c.getPatient());
        persist(() -> db.inTransaction(tx -> {
            if (!mappers.consultations.end(c, end)) {
                throw new DomainException("the consultation for appointment " + a.getAppointmentNumber()
                        + " was already completed in another session");
            }
            if (!mappers.appointments.markCompleted(a, notes)) {
                throw new DomainException("appointment " + a.getAppointmentNumber() + " is no longer ARRIVED");
            }
            mappers.activityLog.insert(entry);
            return null;
        }));
        c.end(end, notes);
        reg.activityLog().add(entry);
        currentConsultation = null;
        return "Consultation completed; appointment " + a.getAppointmentNumber() + " is COMPLETED.\n  "
                + c.summary();
    }

    // View Clinical Record, limited to one appointment: the same authorization as CO7, the access
    // (or the denied attempt) is logged
    public String viewConsultation(String appointmentNumber) {
        checkUsable();
        Appointment a = authorizedAppointment(appointmentNumber);
        Consultation c = a.getConsultation();
        if (c == null) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " has no consultation");
        }
        log("open clinical record", "ClinicalRecord", a.getPatient());
        return clinicalSummary(c);
    }

    // the current professional's appointments of today (UC2 step 1: "the day's list"); no clinical data
    public List<Appointment> getMyAppointmentsToday() {
        checkUsable();
        HealthcareProfessional hp = currentUser.getProfessional();
        if (hp == null) {
            throw new DomainException("access denied: only a healthcare professional account has a day's list");
        }
        List<Appointment> result = new ArrayList<>();
        for (Appointment a : reg.appointments().getAll()) {
            if (a.isScheduledWith(hp) && SystemDate.today().equals(a.getDate())) {
                result.add(a);
            }
        }
        result.sort((x, y) -> x.getStartTime().compareTo(y.getStartTime()));
        return result;
    }

    // the consultation underway in this session, or null
    public Consultation getCurrentConsultation() {
        return currentConsultation;
    }

    // CO7 2a: the appointment, if the current user is the professional it is scheduled with;
    // otherwise "access denied" is logged (and committed) and nothing about the patient is returned
    private Appointment authorizedAppointment(String appointmentNumber) {
        Appointment a = reg.appointments().find(appointmentNumber);
        if (a == null) {
            throw new DomainException("no appointment " + appointmentNumber);
        }
        if (!currentUser.hasClinicalAccess() || !a.isScheduledWith(currentUser.getProfessional())) {
            log("access denied", "ClinicalRecord", a.getPatient());
            throw new DomainException("access denied: only the healthcare professional of appointment "
                    + a.getAppointmentNumber() + " can open this clinical information");
        }
        return a;
    }

    private Consultation requireConsultation() {
        checkUsable();
        Consultation c = currentConsultation;
        if (c == null) {
            throw new DomainException("start or resume a consultation first");
        }
        if (!c.getAppointment().isScheduledWith(currentUser.getProfessional())) {
            throw new DomainException("access denied: this consultation belongs to another professional");
        }
        c.checkUnderway();
        return c;
    }

    private static DomainException notUnderway(Consultation c) {
        return new DomainException("the consultation for appointment " + c.getAppointment().getAppointmentNumber()
                + " is no longer underway (completed in another session)");
    }

    private static LocalDate[] parseTimeFrame(String frame) {
        String[] parts = frame == null ? new String[0] : frame.trim().split("\\s+to\\s+");
        try {
            if (parts.length != 2) {
                throw new DateTimeParseException("", "", 0);
            }
            LocalDate from = LocalDate.parse(parts[0].trim());
            LocalDate to = LocalDate.parse(parts[1].trim());
            if (from.isAfter(to)) {
                throw new DomainException("the preferred time frame starts after it ends");
            }
            if (to.isBefore(SystemDate.today())) {
                throw new DomainException("the preferred time frame is in the past");
            }
            return new LocalDate[]{from, to};
        } catch (DateTimeParseException e) {
            throw new DomainException("the preferred time frame must look like 2026-12-01 to 2026-12-31");
        }
    }

    // the limited summary shown to the authorized professional (CO7 step 2)
    private String clinicalSummary(Consultation current) {
        Appointment a = current.getAppointment();
        Patient p = a.getPatient();
        ClinicalRecord record = p.getClinicalRecord();
        StringBuilder s = new StringBuilder();
        s.append("Clinical record ").append(record.getRecordNumber()).append(": ").append(p.getPatientId()).append(' ')
                .append(p.getFullName()).append(", born ").append(p.getDateOfBirth() == null ? "?" : p.getDateOfBirth());
        s.append("\n  Appointment ").append(a.getAppointmentNumber()).append(": ").append(a.getDate()).append(' ')
                .append(a.getStartTime()).append('-').append(a.getEndTime()).append(", ")
                .append(a.getServiceType().getName()).append(", ").append(a.getStatus());
        if (a.getArrivalTime() != null) {
            s.append(" (arrived ").append(a.getArrivalTime().toLocalTime()).append(')');
        }
        s.append("\n  Earlier consultations:");
        boolean any = false;
        for (Consultation c : record.getHistory()) {
            if (c != current) {
                any = true;
                s.append("\n    ").append(c.getDate()).append(" (").append(c.getAppointment().getAppointmentNumber())
                        .append("): ").append(c.getDiagnoses().isEmpty() ? "no diagnosis" : c.getDiagnoses().toString());
            }
        }
        if (!any) {
            s.append(" none");
        }
        s.append("\n  ").append(current.summary());
        return s.toString();
    }

    private void requireAdministrative(String operation) {
        checkUsable();
        if (!currentUser.role().isAdministrative()) {
            throw new DomainException("access denied: only administrative staff can " + operation);
        }
    }

    private void requireStaffOrProfessional(String operation) {
        checkUsable();
        Role r = currentUser.role();
        if (!r.isAdministrative() && r != Role.HEALTHCARE_PROFESSIONAL) {
            throw new DomainException("access denied: a " + r + " account cannot " + operation);
        }
    }

    // the unfinished work of this session (nothing of it is stored, except an underway consultation,
    // which stays in the database and can be resumed)
    private void clearWorkflows() {
        cancelBooking();
        currentAvailability = null;
        arrivalPatient = null;
        currentConsultation = null;
    }



    // ---------------- persistence helpers -------------------------------

    @FunctionalInterface
    private interface Step<T> {
        T run();
    }

    // runs a transaction; if it fails, memory is rebuilt from the (rolled back) database
    private <T> T persist(Step<T> transaction) {
        checkUsable();
        try {
            return transaction.run();
        } catch (RuntimeException e) {
            recover(e);
            throw e;
        }
    }

    // a log entry on its own (CO1, CO27): stored first, then kept in memory
    private void log(String action, String recordType, Patient p) {
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, action, recordType, p);
        db.runInTransaction(c -> mappers.activityLog.insert(entry));
        reg.activityLog().add(entry);
    }

    // after a rollback: forget the unfinished workflows and reload every registry
    private void recover(RuntimeException failure) {
        String consultationOf = currentConsultation == null ? null
                : currentConsultation.getAppointment().getAppointmentNumber();
        currentAppointment = null;
        currentAvailability = null;
        proposedSlots.clear();
        arrivalPatient = null;
        currentConsultation = null;
        try {
            Registries fresh = loader.load();
            currentUser = findUser(fresh, username);
            reg = fresh;
            // an underway consultation is stored: keep working on it if the database still says so
            Appointment a = fresh.appointments().find(consultationOf);
            if (a != null && a.getConsultation() != null && a.getConsultation().isUnderway()
                    && a.isScheduledWith(currentUser.getProfessional())) {
                currentConsultation = a.getConsultation();
            }
        } catch (RuntimeException reloadFailure) {
            failure.addSuppressed(reloadFailure);
            broken = true;
        }
    }

    private void checkUsable() {
        if (broken) {
            throw new PersistenceException("the program could not reload its data after a database error; restart it");
        }
    }

    private Appointment requireBooking() {
        checkUsable();
        if (currentAppointment == null) {
            throw new DomainException("start a booking first");
        }
        return currentAppointment;
    }

    private Availability requireAvailability() {
        checkUsable();
        if (currentAvailability == null) {
            throw new DomainException("start an availability first");
        }
        return currentAvailability;
    }

    private static String key(String slotId) {
        return slotId.trim().toUpperCase(Locale.ROOT);
    }



    // ---------------- lookups for the menu -------------------------------

    public ServiceType findServiceType(String id) {
        return reg.serviceTypes().find(id);
    }

    public MedicalSpecialty findSpecialty(String name) {
        return reg.specialties().find(name);
    }


    public HealthcareProfessional findProfessional(String id) {
        return reg.professionals().find(id);
    }

    public List<ServiceType> getServiceTypes() {
        return reg.serviceTypes().getAll();
    }


    public List<HealthcareProfessional> getProfessionals() {
        return reg.professionals().getAll();
    }

    // the stored activity log (loaded when asked, it is not kept in memory at start-up)
    public List<ActivityLogEntry> getStoredActivityLog() {
        return loader.loadActivityLog(reg);
    }

    // the registries in use (they are replaced by fresh ones after a failed transaction)
    public Registries getRegistries() {
        return reg;
    }

    public UserAccount getCurrentUser() {
        return currentUser;
    }

}
