package ats.controller;
import ats.domain.*;
import ats.persistence.DataLoader;
import ats.persistence.Database;
import ats.persistence.Mappers;
import ats.persistence.PersistenceException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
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
public class Console {

    private final Database db;
    private final Mappers mappers;
    private final DataLoader loader;
    private final String username;

    private Registries reg;
    private UserAccount currentUser;
    private Appointment currentAppointment;
    private Availability currentAvailability;
    // ids of the slots proposed by the last specifyService of the current booking (CO3 -> CO4)
    private final Set<String> proposedSlots = new HashSet<>();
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
        checkUsable();
        List<Patient> matches = reg.patients().search(criteria);
        log("search patients", "Patient", null);

        if (matches.isEmpty()) {
            throw new DomainException("no patient found");
        }
        return matches;
    }


    // CO2
    public String startNewBooking(String patientId) {
        checkUsable();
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
        checkUsable();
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
        checkUsable();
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
        checkUsable();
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
        checkUsable();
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
        currentAppointment = null;
        currentAvailability = null;
        proposedSlots.clear();
        try {
            Registries fresh = loader.load();
            currentUser = findUser(fresh, username);
            reg = fresh;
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
