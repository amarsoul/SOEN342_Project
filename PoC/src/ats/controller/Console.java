package ats.controller;
import ats.calendar.CalendarExportException;
import ats.calendar.CalendarGateway;
import ats.calendar.IcsCalendarGateway;
import ats.domain.*;
import ats.persistence.DataLoader;
import ats.persistence.Database;
import ats.persistence.Mappers;
import ats.persistence.PersistenceException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
// Phase 3b: UC3 Issue Referral (CO14-CO19), Record External Referral, referral use in UC1 and Confirm
// Pending Appointment, with the same rules: role checked here, one transaction per change, rechecks
// against the database inside the transaction, reload on failure.
// Phase 3c: Cancel Appointment (CO29, with Identify Eligible Waitlisted Patients), Reschedule
// Appointment, the waiting list (CO20, CO28, CO30-CO34, acceptance through UC1) and the resources
// (CO35, CO36, with the D-09 check of existing bookings). Every status change is a conditional SQL
// update from the expected status, so a change made by another program is refused, never overwritten.
// Task 7: iCal export (staff): the booked appointments of a professional, a patient or a referral type
// are read from the database in one read-only snapshot as privacy-safe CalendarEvents and handed to the
// CalendarGateway, which alone knows the iCalendar format and writes the .ics file.
public class Console {

    // iCal export: the default destination (relative to the folder the program is started from)
    public static final String DEFAULT_CALENDAR_FILE = "data/exports/appointments.ics";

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
    // UC3: the Draft referral of this session (not stored: the schema has no DRAFT status, D-19)
    private Referral currentReferral;
    // Confirm Pending Appointment: the last list shown, the selected request and the slots proposed for it
    private List<Appointment> pendingList = List.of();
    private Appointment currentPending;
    private final Set<String> pendingProposedSlots = new HashSet<>();
    // UC1 7a: the last specifyService of the current booking found no slot (CO20 is then allowed)
    private boolean noSlotsFound = false;
    // Reschedule Appointment: the appointment being moved, the slots proposed for it, the chosen slot
    private Appointment currentReschedule;
    private final Set<String> rescheduleProposedSlots = new HashSet<>();
    private TimeSlot rescheduleSlot;
    // Telephone offers, kept for this session only (they are not stored; D-25 style session state):
    //  - freedSlots: slot code -> code of the service whose appointment freed it (cancel or reschedule),
    //    so CO29's "requested service = the cancelled appointment's service" also applies to the offer;
    //  - unansweredOffers: slot code -> ids of the entries that did not answer an offer of that slot,
    //    which CO30 (G) skips for that slot. Both are cleared when the user switches account or the
    //    program ends; a failed transaction keeps them (they record calls that were made).
    private final Map<String, String> freedSlots = new HashMap<>();
    private final Map<String, Set<Long>> unansweredOffers = new HashMap<>();
    // Task 11, Request Appointment: the request being prepared in this session (not stored until submitted),
    // the slots proposed by its last search, and whether that search found none (waiting list then allowed)
    private Appointment currentRequest;
    private final Set<String> requestProposedSlots = new HashSet<>();
    private boolean requestNoSlots = false;
    private boolean broken = false;
    // the iCal export Gateway (p03.iter3.pdf: "Use Gateway pattern to interface the domain with the iCal
    // export library")
    private CalendarGateway calendarGateway = new IcsCalendarGateway();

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

    // what exportCalendar returns: how many appointments were written, from which date, for which
    // selection, and the file
    public record CalendarExport(int exported, LocalDate fromDate, String selection, Path file) {}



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
        noSlotsFound = false;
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
            noSlotsFound = true;   // UC1 7a: the patient may now be added to the waiting list (CO20)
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
            scheduleAcceptedOffer(offer, ts, a);
            mappers.activityLog.insert(entry);
            return n;
        }));

        reg.activityLog().add(entry);
        currentAppointment = null;
        proposedSlots.clear();
        noSlotsFound = false;
        forgetOfferSession(ts);
        return number;
    }

    // CO5 step 2 (T1): the in-memory hold protects only this program; check the stored state too:
    // the slot is free, its stored offer (if any) is this patient's and is the one this program knows,
    // the service's stored resource requirements are the ones in memory, and every resource has room.
    private void recheckBooking(Appointment a, TimeSlot ts) {
        if (!mappers.timeSlots.exists(ts) || mappers.appointments.isSlotOccupied(ts)
                || mappers.waitingList.isOfferedToAnotherPatient(ts, a.getPatient())) {
            throw new DomainException("slot no longer available");
        }
        checkStoredOffer(ts);
        checkRequirementsUnchanged(a.getServiceType());
        for (ResourceRequirement rr : a.getServiceType().getRequirements()) {
            Resource r = rr.getResource();
            if (mappers.appointments.quantityInUse(r, ts) + rr.getQuantityNeeded() > mappers.appointments.quantity(r)) {
                throw new DomainException("slot no longer available (" + r.getName() + " is fully used at that time)");
            }
        }
    }

    // the offer of ts in the database must be the one this program knows (made, accepted, declined or
    // withdrawn by another program otherwise): the transaction is refused and the data is reloaded
    private void checkStoredOffer(TimeSlot ts) {
        long[] stored = mappers.waitingList.offerOf(ts);
        WaitingListEntry known = ts.getOffer();
        if (stored == null && known != null) {
            throw new DomainException("the waiting list offer of slot " + ts.getId() + " was closed in another session; "
                    + "the data was reloaded, select the slot again");
        }
        if (stored != null && (known == null || known.getDbId() != stored[0])) {
            throw new DomainException("slot " + ts.getId() + " was offered to a waiting list patient in another session; "
                    + "the data was reloaded, select the slot again");
        }
    }

    // the stored resource requirements of st must be the ones this program uses for its capacity check
    private void checkRequirementsUnchanged(ServiceType st) {
        Map<Long, Integer> inMemory = new HashMap<>();
        for (ResourceRequirement rr : st.getRequirements()) {
            inMemory.put(rr.getResource().getDbId(), rr.getQuantityNeeded());
        }
        if (!mappers.serviceTypes.requirementsOf(st).equals(inMemory)) {
            throw new DomainException("the resource requirements of " + st.getName() + " were changed in another "
                    + "session; the data was reloaded, search again");
        }
    }

    // CO5 (G): the slot was offered to this patient: the entry becomes Scheduled with the appointment
    private void scheduleAcceptedOffer(WaitingListEntry offer, TimeSlot ts, Appointment a) {
        if (offer != null && offer.concerns(a.getPatient()) && !mappers.waitingList.markScheduled(offer, ts, a)) {
            throw new DomainException("the waiting list offer of slot " + ts.getId() + " was closed in another session");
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



    // ---------Request Appointment (Task 11) ----------------
    //
    // A Patient account requests an appointment for its own patient; Administrative Staff and the Clinic
    // Administrator request one for any patient. Healthcare professionals cannot. The request reserves a
    // bookable slot and is stored as Requested, with NO appointment number: staff confirm it (Confirm
    // Pending Appointment, the same row then gets the next A-number) or reject it (Cancelled, slot freed).
    // Until submitAppointmentRequest commits, nothing is stored; a selection is only held in memory.
    // Rules: the referral rule is UC1's (a service that requires a referral needs an Open or Scheduled
    // referral covering the professional); the referral is linked to the request but becomes Scheduled
    // only when staff confirm it. A slot offered to a waiting-list patient is never proposed or reserved
    // (an offer is accepted through UC1). A rejected request does not open a CO30 freed-slot offer.

    // the patient a request is for: a Patient account only its own patient (the id may be blank, any other
    // id is refused), administrative roles any registered patient; other roles are refused
    private Patient requestPatient(String patientId) {
        checkUsable();
        Role role = currentUser.role();
        if (role == Role.PATIENT) {
            Person own = currentUser.getPerson();
            if (!(own instanceof Patient p) || reg.patients().find(p.getPatientId()) != p) {
                throw new DomainException("access denied: this patient account is not linked to a registered patient");
            }
            if (!blank(patientId) && !patientId.trim().equalsIgnoreCase(p.getPatientId())) {
                throw new DomainException("access denied: a patient account can request appointments only for its own "
                        + "patient");
            }
            return p;
        }
        if (!role.isAdministrative()) {
            throw new DomainException("access denied: a " + role + " account cannot request appointments");
        }
        Patient p = blank(patientId) ? null : reg.patients().find(patientId.trim());
        if (p == null) {
            throw new DomainException("no patient with id " + (patientId == null ? "" : patientId.trim()));
        }
        return p;
    }

    // for the menu: refused before anything is asked when this account cannot request appointments
    public void requireAppointmentRequestAccess() {
        checkUsable();
        Role role = currentUser.role();
        if (role != Role.PATIENT && !role.isAdministrative()) {
            throw new DomainException("access denied: a " + role + " account cannot request appointments");
        }
    }

    // whether this account requests for itself (a Patient account): the menu then asks no patient id
    public boolean requestsForOwnPatient() {
        return currentUser.role() == Role.PATIENT;
    }

    // starts a request for the patient (an earlier unfinished request of this session is discarded);
    // returns the patient's summary. Nothing is stored.
    public String startAppointmentRequest(String patientId) {
        Patient p = requestPatient(patientId);
        cancelAppointmentRequest();
        currentRequest = new Appointment(p, currentUser);   // not registered: it is not an appointment yet
        return p.getSummary();
    }

    // the slots the request may reserve: bookable for the service (provided, free, long enough, resources),
    // from today on inside the dates, not offered to a waiting-list patient, and (if the service requires a
    // referral) of a professional covered by one of the patient's valid referrals. Sorted by date, time,
    // professional and slot id. An earlier selection of this request is released (memory only).
    public List<TimeSlot> searchAppointmentRequestSlots(String serviceTypeId, LocalDate fromDate, LocalDate toDate) {
        Appointment a = requireRequest();
        requestProposedSlots.clear();
        requestNoSlots = false;
        ServiceType st = blank(serviceTypeId) ? null : reg.serviceTypes().find(serviceTypeId.trim());
        if (st == null) {
            throw new DomainException("no service type with id " + (serviceTypeId == null ? "" : serviceTypeId.trim()));
        }
        if (fromDate == null || toDate == null) {
            throw new DomainException("both dates are required");
        }
        if (fromDate.isAfter(toDate)) {
            throw new DomainException("the from date is after the to date");
        }
        LocalDate today = SystemDate.today();
        if (toDate.isBefore(today)) {
            throw new DomainException("the date range ends on " + toDate + ", which is past");
        }
        a.releaseSlot();
        a.setServiceType(st);
        a.setPreferredTimeFrame(fromDate, toDate);

        LocalDate from = fromDate.isBefore(today) ? today : fromDate;
        boolean referralMissing = false;
        List<TimeSlot> slots = new ArrayList<>();
        for (HealthcareProfessional hp : st.getProviders()) {
            if (st.isRequiresReferral() && a.getPatient().findValidReferral(st.getSpecialty(), hp) == null) {
                referralMissing = true;
                continue;
            }
            for (TimeSlot ts : hp.getBookableSlots(from, toDate, st, a)) {
                if (ts.getOffer() == null) {
                    slots.add(ts);
                }
            }
        }
        slots.sort(TimeSlots.BY_DATE_AND_TIME.thenComparing(TimeSlot::getId));
        if (slots.isEmpty()) {
            if (referralMissing && st.isRequiresReferral()
                    && st.getProviders().stream().noneMatch(hp -> a.getPatient().findValidReferral(st.getSpecialty(), hp) != null)) {
                throw new DomainException(st.getName() + " requires a referral and patient "
                        + a.getPatient().getPatientId() + " has no valid referral for it");
            }
            requestNoSlots = true;   // the patient may now choose to be placed on the waiting list
            throw new DomainException("no slots available");
        }
        for (TimeSlot ts : slots) {
            requestProposedSlots.add(key(ts.getId()));
        }
        return slots;
    }

    // selects one of the slots proposed by the last search; it is checked again and held in memory only
    public String selectAppointmentRequestSlot(String slotId) {
        Appointment a = requireRequest();
        if (a.getServiceType() == null) {
            throw new DomainException("search for slots first");
        }
        TimeSlot ts = blank(slotId) ? null : reg.timeSlots().find(slotId.trim());
        if (ts == null) {
            throw new DomainException("no time slot with id " + (slotId == null ? "" : slotId.trim()));
        }
        if (!requestProposedSlots.contains(key(ts.getId()))) {
            throw new DomainException("slot " + ts.getId() + " is not in the proposed list for "
                    + a.getPreferredTimeFrame());
        }
        if (ts.getOffer() != null) {
            throw new DomainException("slot " + ts.getId() + " is offered to a waiting list patient");
        }
        if (!a.selectSlot(ts)) {
            throw new DomainException(a.rejectionReason(ts));
        }
        return a.details();
    }

    // stores the request: ONE transaction (BEGIN IMMEDIATE) re-checks the slot in the database (free, not
    // offered, requirements unchanged, capacity, referral still valid) and inserts the Requested row with
    // its slot and resource allocations and the log entry. No appointment number is used. On a failure
    // nothing is stored and the data is reloaded.
    public String submitAppointmentRequest() {
        Appointment a = requireRequest();
        Patient p = requestPatient(a.getPatient().getPatientId());   // the account may have changed (option 10)
        if (p != a.getPatient()) {
            throw new DomainException("access denied: this request is for another patient");
        }
        TimeSlot ts = a.getTimeSlot();
        if (ts == null) {
            throw new DomainException("select a time slot first");
        }
        if (ts.getOffer() != null) {
            throw new DomainException("slot " + ts.getId() + " is offered to a waiting list patient");
        }
        Referral referral = a.getReferral();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "request appointment", "Appointment", p);
        persist(() -> db.inTransaction(c -> {
            recheckBooking(a, ts);
            if (mappers.waitingList.offerOf(ts) != null) {
                throw new DomainException("slot no longer available (offered to a waiting list patient)");
            }
            if (referral != null && !mappers.referrals.isActive(referral)) {
                throw new DomainException("referral " + referral.getReferralNumber() + " is no longer valid");
            }
            mappers.appointments.insert(a);
            mappers.activityLog.insert(entry);
            return null;
        }));
        a.markSlotReserved();
        reg.appointments().register(a);
        reg.activityLog().add(entry);
        currentRequest = null;
        requestProposedSlots.clear();
        requestNoSlots = false;
        return "Appointment request submitted. Status: REQUESTED. Awaiting administrative confirmation."
                + "\n  Date and time: " + a.getDate() + " " + a.getStartTime() + "-" + a.getEndTime()
                + "\n  Service: " + a.getServiceType().getName()
                + "\n  Professional: " + a.getProfessional().getProfession() + " " + a.getProfessional().getFullName()
                + "\n  Location: " + ts.getLocation().getName()
                + (referral == null ? "" : "\n  Referral: " + referral.getReferralNumber());
    }

    // abandons the unfinished request: only its in-memory selection is released, nothing is stored
    public void cancelAppointmentRequest() {
        requestProposedSlots.clear();
        requestNoSlots = false;
        if (currentRequest == null) {
            return;
        }
        currentRequest.releaseSlot();
        currentRequest = null;
    }

    // after a search found no slot, and only if the user chooses it: the patient is placed on the waiting
    // list for the request's service, its specialty and dates (CO28 rules: a Patient account only itself,
    // priority Routine; staff give the priority). The unfinished request is then discarded.
    public WaitingListEntry addRequestToWaitingList(String reason, Priority priority, String professionalId) {
        Appointment a = requireRequest();
        if (a.getServiceType() == null || !requestNoSlots) {
            throw new DomainException("a waiting list placement is offered only when no slot was found for the "
                    + "requested service and dates");
        }
        ServiceType st = a.getServiceType();
        LocalDate[] range = a.preferredDates();
        WaitingListEntry w = requestWaitingListPlacement(a.getPatient().getPatientId(), professionalId,
                st.getSpecialty() == null ? null : st.getSpecialty().getName(), st.getId(),
                range[0], range[1], reason, priority);
        cancelAppointmentRequest();
        return w;
    }

    private Appointment requireRequest() {
        checkUsable();
        if (currentRequest == null) {
            throw new DomainException("start an appointment request first");
        }
        return currentRequest;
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
            for (HealthcareProfessional ep : reg.professionals().getExternals()) {
                if (professionalId != null && (ep.getId().equalsIgnoreCase(professionalId.trim())
                        || ep.getLicenceNumber().equalsIgnoreCase(professionalId.trim()))) {
                    throw new DomainException(ep.getId() + " " + ep.getFullName() + " is an external physician; "
                            + "external physicians do not use the system and get no account");
                }
            }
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



    // ------------- Register Patient (Administrative Staff, Task 10) -------------

    // what staff enter: identification and contact details, the optional health insurance number (RAMQ or
    // private insurer) and an optional username for a demo PATIENT account (blank = no account)
    public record NewPatient(String firstName, String lastName, String phone, LocalDate dateOfBirth,
                             String insuranceNumber, String address, String username) {}

    // what registerPatient returns: the new identifiers and a summary that does not show the full
    // insurance number. username is null when no account was created.
    public record PatientRegistration(String patientId, String recordNumber, String username, String summary) {}

    // refuses a user who may not register patients (the menu calls it before asking for the details)
    public void requirePatientRegistrationAccess() {
        requireAdministrative("register patients");
    }

    public PatientRegistration registerPatient(String firstName, String lastName, String phone, LocalDate dateOfBirth,
                                               String insuranceNumber, String address, String username) {
        return registerPatient(new NewPatient(firstName, lastName, phone, dateOfBirth, insuranceNumber, address, username));
    }

    // Register Patient (also UC1 extension 3a): the system assigns the next PT<n>, opens the clinical record
    // CR<n>, optionally creates a PATIENT account for this patient only, and logs the registration, all in
    // ONE transaction (BEGIN IMMEDIATE). The number and the uniqueness of the insurance number and username
    // are checked against the database inside the transaction, so another program that registered patients
    // since start-up is taken into account. If anything fails, nothing is stored and memory is reloaded.
    public PatientRegistration registerPatient(NewPatient form) {
        requireAdministrative("register patients");
        if (form == null) {
            throw new DomainException("the patient's details are missing");
        }
        Patients.Details details = Patients.Details.of(form.firstName(), form.lastName(), form.phone(),
                form.dateOfBirth(), form.insuranceNumber(), form.address());
        String ins = details.insuranceNumber();
        if (ins != null && reg.patients().findByInsuranceNumber(ins) != null) {
            throw new DomainException("the health insurance number is already registered for patient "
                    + reg.patients().findByInsuranceNumber(ins).getPatientId());
        }
        String name = blank(form.username()) ? null : form.username().trim();
        if (name != null) {
            if (!name.matches("[A-Za-z0-9._-]{3,30}")) {
                throw new DomainException("a username has 3 to 30 letters, digits, '.', '_' or '-'");
            }
            if (reg.users().find(name) != null) {
                throw new DomainException("the username " + name + " is already used");
            }
        }
        int knownHighest = reg.patients().highestNumber();
        Patient[] saved = {null};
        UserAccount[] account = {null};
        List<ActivityLogEntry> entries = new ArrayList<>();
        boolean otherProgram = persist(() -> db.inTransaction(c -> {
            if (ins != null) {
                String holder = mappers.patients.findByInsuranceNumber(ins);
                if (holder != null) {
                    throw new DomainException("the health insurance number is already registered for patient " + holder);
                }
            }
            if (name != null && mappers.users.roleOf(name) != null) {
                throw new DomainException("the username " + name + " is already used");
            }
            int storedHighest = mappers.patients.highestNumber();
            Patient p = reg.patients().newPatient(reg.patients().nextPatientId(storedHighest), details);
            mappers.patients.insert(p);   // the patient and its clinical record (Dependent Mapping)
            ActivityLogEntry registered = reg.activityLog().newEntry(currentUser, "register patient", "Patient", p);
            mappers.activityLog.insert(registered);
            entries.add(registered);
            UserAccount u = null;
            if (name != null) {
                u = new UserAccount(name, Role.PATIENT.accountRole(), p);   // always the patient just registered
                mappers.users.insert(u);
                ActivityLogEntry created = reg.activityLog().newEntry(currentUser, "create user account", "UserAccount", p);
                mappers.activityLog.insert(created);
                entries.add(created);
            }
            saved[0] = p;
            account[0] = u;
            return storedHighest > knownHighest;
        }));
        Patient p = saved[0];
        if (otherProgram) {
            // another program registered patients since start-up: reload, so they are known here too
            reloadAfterCommit();
            p = reg.patients().find(p.getPatientId());
        } else {
            reg.patients().register(p);
            if (account[0] != null) {
                reg.users().register(account[0]);
            }
            entries.forEach(reg.activityLog()::add);
        }
        String recordNumber = p.getClinicalRecord().getRecordNumber();
        String username = account[0] == null ? null : account[0].getUsername();
        String summary = "Patient " + p.getPatientId() + " " + p.getFullName() + " registered (born " + p.getDateOfBirth()
                + "). Clinical record " + recordNumber + " opened. "
                + (p.getInsuranceNumber() == null ? "No health insurance number recorded."
                        : "Health insurance number recorded (" + masked(p.getInsuranceNumber()) + ").")
                + (username == null ? " No patient account was created."
                        : " Patient account " + username + " created (demo account selector, no password).");
        return new PatientRegistration(p.getPatientId(), recordNumber, username, summary);
    }

    // only the last 2 characters of an insurance number are shown
    private static String masked(String insuranceNumber) {
        String s = insuranceNumber.replace(" ", "");
        return s.length() <= 4 ? "****" : "*".repeat(s.length() - 2) + s.substring(s.length() - 2);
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
        List<Appointment> today = new ArrayList<>(reg.appointments().findFor(p, SystemDate.today()));
        today.removeIf(Appointment::isPendingRequest);   // Task 11: a request has no number yet, it cannot arrive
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
    // no professional and no number; staff confirm or reject it later (Confirm Pending Appointment).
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
            // Task 11: a pending request (no number yet) is not part of the professional's day
            if (a.isScheduledWith(hp) && SystemDate.today().equals(a.getDate()) && !a.isPendingRequest()) {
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


    // ------------- UC3 issue referral (Healthcare Professional practising at the clinic) -------------

    // CO14: a Draft referral for the patient, issued by the current professional; returns the summary.
    // An earlier unfinished draft is discarded (nothing of it was stored).
    public String startReferral(String patientId) {
        HealthcareProfessional hp = requireReferringProfessional();
        Patient p = patientId == null ? null : reg.patients().find(patientId);
        if (p == null) {
            throw new DomainException("no patient with id " + patientId);
        }
        currentReferral = Referral.draft(p, hp, SystemDate.today());
        return p.getSummary();
    }

    // CO15: the specialty must be practised by a professional at a clinic location (4a otherwise);
    // returns those professionals
    public List<HealthcareProfessional> setRequestedSpecialty(String specialty) {
        Referral r = requireDraft();
        MedicalSpecialty ms = offeredSpecialty(specialty);
        r.setRequestedSpecialty(ms);
        return reg.professionals().practising(ms);
    }

    // CO16: a specific professional, who must practise at the clinic (3a)
    public HealthcareProfessional setRequestedProfessional(String professionalId) {
        Referral r = requireDraft();
        HealthcareProfessional hp = clinicProfessional(professionalId);
        r.setRequestedProfessional(hp);
        return hp;
    }

    // CO17
    public void enterReferralDetails(String clinicalReason, Priority priority) {
        requireDraft().enterDetails(clinicalReason, priority);
    }

    // UC3 6b, for the menu: the patient's active referrals for the same specialty or professional (the
    // clinical reason only of those the professional may read)
    public List<ReferralView> getSimilarActiveReferrals() {
        return views(reg.referrals().similarActive(requireDraft()));
    }

    // CO18 without confirming 6b: a ReferralWarning is thrown if a similar active referral exists
    public String submitReferral() {
        return submitReferral(false);
    }

    // CO18: the draft becomes Open with a new number R<n>, and is stored with its log entry (one
    // transaction). If anything fails, nothing is stored and the draft stays in the session to be corrected.
    // submitDespiteActiveReferral: the professional saw the 6b warning and submits anyway.
    public String submitReferral(boolean submitDespiteActiveReferral) {
        Referral r = requireDraft();
        String missing = r.missingInformation();
        if (missing != null) {
            throw new DomainException(missing);
        }
        if (r.getRequestedSpecialty() != null) {
            offeredSpecialty(r.getRequestedSpecialty().getName());   // still offered (4a)
        }
        if (r.getRequestedProfessional() != null && !r.getRequestedProfessional().practisesAtClinic()) {
            throw new DomainException(r.getRequestedProfessional().getFullName() + " no longer practises at the clinic");
        }
        List<Referral> similar = reg.referrals().similarActive(r);
        if (!similar.isEmpty() && !submitDespiteActiveReferral) {
            throw new ReferralWarning(views(similar));
        }
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "issue referral", "Referral", r.getPatient());
        String number = persist(() -> db.inTransaction(c -> {
            String n = reg.referrals().nextReferralNumber(mappers.referrals.highestNumber());
            r.submit(n);
            mappers.referrals.insert(r);
            mappers.activityLog.insert(entry);
            return n;
        }));
        reg.referrals().register(r);
        reg.activityLog().add(entry);
        currentReferral = null;
        return "Referral " + number + " issued (OPEN): " + r.describe();
    }

    // CO19: the draft is forgotten; it was never stored and used no number
    public void cancelReferral() {
        currentReferral = null;
    }

    public Referral getCurrentReferral() {
        return currentReferral;
    }

    private HealthcareProfessional requireReferringProfessional() {
        checkUsable();
        HealthcareProfessional hp = currentUser.getProfessional();
        if (hp == null || !hp.practisesAtClinic()) {
            throw new DomainException("access denied: only a healthcare professional practising at the clinic "
                    + "can issue referrals");
        }
        return hp;
    }

    private Referral requireDraft() {
        HealthcareProfessional hp = requireReferringProfessional();
        if (currentReferral == null) {
            throw new DomainException("start a referral first");
        }
        if (currentReferral.getIssuedBy() != hp) {
            throw new DomainException("access denied: this referral is issued by another professional");
        }
        return currentReferral;
    }

    // a specialty (by name or code) practised by a clinic professional at a clinic location (CO15 (G))
    private MedicalSpecialty offeredSpecialty(String specialty) {
        MedicalSpecialty ms = specialty == null || specialty.isBlank() ? null : findSpecialtyByNameOrCode(specialty);
        if (ms == null) {
            throw new DomainException("no specialty " + (specialty == null ? "" : specialty.trim()));
        }
        if (reg.professionals().practising(ms).isEmpty()) {
            throw new DomainException(ms.getName() + " is not offered at the clinic (no professional practises it "
                    + "at a clinic location); choose another specialty or cancel the referral");
        }
        return ms;
    }

    // a clinic professional (by HP code or licence number) who practises at a clinic location
    private HealthcareProfessional clinicProfessional(String professionalId) {
        HealthcareProfessional hp = professionalId == null || professionalId.isBlank() ? null
                : reg.professionals().find(professionalId);
        if (hp == null) {
            if (professionalId != null && !professionalId.isBlank()
                    && reg.professionals().findExternal(professionalId) != null) {
                throw new DomainException(professionalId.trim() + " is an external physician; a referral can only "
                        + "request a professional practising at the clinic");
            }
            throw new DomainException("no professional with id " + (professionalId == null ? "" : professionalId.trim()));
        }
        if (!hp.practisesAtClinic()) {
            throw new DomainException(hp.getFullName() + " does not practise at the clinic");
        }
        return hp;
    }

    private MedicalSpecialty findSpecialtyByNameOrCode(String specialty) {
        MedicalSpecialty ms = reg.specialties().find(specialty);
        if (ms != null) {
            return ms;
        }
        for (MedicalSpecialty m : reg.specialties().getAll()) {
            if (m.getCode() != null && m.getCode().equalsIgnoreCase(specialty.trim())) {
                return m;
            }
        }
        return null;
    }



    // ------------- Record External Referral (Administrative Staff) -------------

    // what staff copy from the referral received from an external physician. The physician is identified
    // by licence number; names and practice address are needed only for a physician not yet recorded.
    // A requested specialty, a requested professional or both.
    public record ExternalReferral(String patientId, String licenceNumber, String physicianFirstName,
                                   String physicianLastName, String practiceAddress, String specialty,
                                   String professionalId, String clinicalReason, Priority priority,
                                   LocalDate dateIssued) {}

    // the external physician already recorded with this licence number, or null (lookup for the menu)
    public HealthcareProfessional findExternalPhysician(String licenceNumber) {
        requireAdministrative("record external referrals");
        return licenceNumber == null || licenceNumber.isBlank() ? null
                : reg.professionals().findExternal(licenceNumber);
    }

    // staff transcribe a referral already issued by an external physician: it is saved as OPEN, issued by
    // the physician, recorded by the current user, with a new R<n> number and a log entry. A physician not
    // yet known is saved in the same transaction (is_external = 1). Nothing is invented: incomplete data
    // is refused with the reason.
    public String recordExternalReferral(ExternalReferral form) {
        requireAdministrative("record external referrals");
        if (form == null) {
            throw new DomainException("the referral is missing");
        }
        Patient p = form.patientId() == null ? null : reg.patients().find(form.patientId());
        if (p == null) {
            throw new DomainException("no patient with id " + form.patientId());
        }
        String licence = form.licenceNumber() == null ? "" : form.licenceNumber().trim();
        if (licence.isEmpty()) {
            throw new DomainException("the licence number of the referring physician is required");
        }
        if (!licence.matches("[A-Za-z0-9-]{1,20}")) {
            throw new DomainException("a licence number has 1 to 20 letters, digits or '-'");
        }
        HealthcareProfessional physician = reg.professionals().findByLicence(licence);
        boolean newPhysician = physician == null;
        if (physician != null && !physician.isExternal()) {
            throw new DomainException("licence " + licence + " belongs to clinic professional " + physician.getId() + " "
                    + physician.getFullName() + "; a clinic professional issues referrals through Issue Referral");
        }
        if (newPhysician) {
            if (blank(form.physicianFirstName()) || blank(form.physicianLastName())) {
                throw new DomainException("the first and last name of the referring physician are required (licence "
                        + licence + " is not recorded yet)");
            }
            physician = reg.professionals().newExternalPhysician(licence, form.physicianFirstName(),
                    form.physicianLastName(), blank(form.practiceAddress()) ? null : form.practiceAddress().trim());
        } else {
            checkSamePhysician(physician, form);
        }
        MedicalSpecialty ms = blank(form.specialty()) ? null : offeredSpecialty(form.specialty());
        HealthcareProfessional requested = blank(form.professionalId()) ? null : clinicProfessional(form.professionalId());
        if (ms == null && requested == null) {
            throw new DomainException("the referral must request a specialty or a professional");
        }
        if (form.dateIssued() == null) {
            throw new DomainException("the date the referral was issued is required");
        }
        if (form.dateIssued().isAfter(SystemDate.today())) {
            throw new DomainException("the date issued " + form.dateIssued() + " is in the future");
        }
        Referral r = Referral.received(p, physician, currentUser, ms, requested, form.clinicalReason(),
                form.priority(), form.dateIssued());
        HealthcareProfessional ep = physician;
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "record external referral", "Referral", p);
        String number = persist(() -> db.inTransaction(c -> {
            if (newPhysician) {
                mappers.professionals.insert(ep);
            }
            String n = reg.referrals().nextReferralNumber(mappers.referrals.highestNumber());
            r.submit(n);
            mappers.referrals.insert(r);
            mappers.activityLog.insert(entry);
            return n;
        }));
        if (newPhysician) {
            reg.professionals().register(ep);
        }
        reg.referrals().register(r);
        reg.activityLog().add(entry);
        return "External referral " + number + " recorded (OPEN): " + r.describe();
    }

    // a known physician: what was typed must agree with what is recorded (nothing is overwritten)
    private static void checkSamePhysician(HealthcareProfessional ep, ExternalReferral form) {
        boolean sameName = (blank(form.physicianFirstName()) || ep.getFirstName().equalsIgnoreCase(form.physicianFirstName().trim()))
                && (blank(form.physicianLastName()) || ep.getLastName().equalsIgnoreCase(form.physicianLastName().trim()));
        if (!sameName) {
            throw new DomainException("licence " + ep.getLicenceNumber() + " is recorded for " + ep.getFullName()
                    + "; check the licence number or the name");
        }
        // the recorded details are not changed in this workflow, so an address that differs, or one given
        // for a physician recorded without an address, is refused rather than silently dropped
        if (!blank(form.practiceAddress()) && ep.getPracticeAddress() == null) {
            throw new DomainException("licence " + ep.getLicenceNumber() + " is recorded without a practice address; "
                    + "the details of a recorded physician are not changed here, so leave the address empty");
        }
        if (!blank(form.practiceAddress())
                && !ep.getPracticeAddress().equalsIgnoreCase(form.practiceAddress().trim())) {
            throw new DomainException("licence " + ep.getLicenceNumber() + " is recorded with the practice address "
                    + ep.getPracticeAddress() + "; leave the address empty to keep it");
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    // the referrals of a patient (staff and professionals), for example before booking a referral-only
    // service. Staff get the number, request, priority, status, referring professional and appointments,
    // never the clinical reason; a professional gets the reason only where mayReadClinicalReason allows.
    public List<ReferralView> getReferralsOf(String patientId) {
        requireStaffOrProfessional("view referrals");
        Patient p = patientId == null ? null : reg.patients().find(patientId);
        if (p == null) {
            throw new DomainException("no patient with id " + patientId);
        }
        return views(p.getReferrals());
    }

    private List<ReferralView> views(List<Referral> referrals) {
        return referrals.stream().map(r -> ReferralView.of(r, mayReadClinicalReason(r))).toList();
    }

    // the clinical reason of a referral is for the clinic professional who issued it, the professional it
    // requests, and a professional with an appointment booked with it (the receiving professional).
    // Administrative staff, including the one who transcribed an external referral, do not get it.
    private boolean mayReadClinicalReason(Referral r) {
        HealthcareProfessional me = currentUser.getProfessional();
        if (me == null || me.isExternal()) {
            return false;
        }
        if (r.getIssuedBy() == me || r.getRequestedProfessional() == me) {
            return true;
        }
        for (Appointment a : r.getAppointments()) {
            if (a.getProfessional() == me) {
                return true;
            }
        }
        return false;
    }



    // ------------- Confirm Pending Appointment (Administrative Staff) -------------

    // the appointments requested earlier and still pending (follow-up requests from CO12), oldest first
    public List<Appointment> listPendingAppointments() {
        requireAdministrative("confirm pending appointments");
        cancelPendingSelection();
        pendingList = List.copyOf(reg.appointments().findPending(currentAppointment));
        return pendingList;
    }

    // selects request number `position` (1, 2, ...) of the last list; returns what staff need to decide
    public String selectPendingAppointment(int position) {
        requireAdministrative("confirm pending appointments");
        cancelPendingSelection();
        if (pendingList.isEmpty()) {
            throw new DomainException("list the pending appointment requests first");
        }
        if (position < 1 || position > pendingList.size()) {
            throw new DomainException("choose a request from 1 to " + pendingList.size());
        }
        Appointment a = pendingList.get(position - 1);
        a.checkPendingRequest();
        currentPending = a;
        return pendingDetails(a);
    }

    // the bookable slots for the request's service inside its preferred time frame (from today on)
    public List<TimeSlot> searchSlotsForPending() {
        Appointment a = requirePending();
        refuseIfReserved(a);
        a.releaseSlot();   // a slot chosen earlier for this request is not kept
        pendingProposedSlots.clear();
        LocalDate[] range = pendingRange(a);
        List<TimeSlot> slots = new ArrayList<>();
        for (HealthcareProfessional hp : a.getServiceType().getProviders()) {
            slots.addAll(hp.getBookableSlots(range[0], range[1], a.getServiceType(), a));
        }
        slots.sort(TimeSlots.BY_DATE_AND_TIME);
        if (slots.isEmpty()) {
            throw new DomainException("no slots available for " + a.getServiceType().getName() + " from " + range[0]
                    + " to " + range[1] + "; reject the request or try again later");
        }
        for (TimeSlot ts : slots) {
            pendingProposedSlots.add(key(ts.getId()));
        }
        return slots;
    }

    // holds one of the proposed slots for the request (same rules as CO4: provided by the professional,
    // still bookable, referral, waiting list offer, resources); returns the appointment details
    public String selectSlotForPending(String slotId) {
        Appointment a = requirePending();
        refuseIfReserved(a);
        TimeSlot ts = slotId == null ? null : reg.timeSlots().find(slotId);
        if (ts == null) {
            throw new DomainException("no time slot with id " + slotId);
        }
        if (!pendingProposedSlots.contains(key(ts.getId()))) {
            throw new DomainException("slot " + ts.getId() + " is not in the proposed list for "
                    + a.getPreferredTimeFrame());
        }
        checkInRange(a, ts);
        if (!a.selectSlot(ts)) {
            throw new DomainException(a.rejectionReason(ts));
        }
        return a.details();
    }

    // confirmation: rechecked in the database (still pending, slot free, offers, resources, referral),
    // then number, slot, professional, times, Confirmed, resources, referral Scheduled and the log entry,
    // all in one transaction. The follow-up link is kept.
    public String confirmPendingAppointment() {
        Appointment a = requirePending();
        if (a.hasReservedSlot()) {
            return confirmReservedRequest(a);
        }
        TimeSlot ts = a.getTimeSlot();
        if (ts == null) {
            throw new DomainException("select a time slot first");
        }
        checkInRange(a, ts);
        if (!ts.getProfessional().provides(a.getServiceType())) {
            throw new DomainException(ts.getProfessional().getFullName() + " does not provide " + a.getServiceType().getName());
        }
        WaitingListEntry offer = ts.getOffer();
        Referral referral = a.getReferral();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "confirm pending appointment", "Appointment",
                a.getPatient());
        String number = persist(() -> db.inTransaction(c -> {
            if (!mappers.appointments.isStillPending(a)) {
                throw notPending();
            }
            recheckBooking(a, ts);
            String n = reg.appointments().nextAppointmentNumber(mappers.appointments.highestNumber());
            a.confirm(n);
            if (!mappers.appointments.confirmPending(a)) {
                throw notPending();
            }
            if (referral != null && !mappers.referrals.markScheduled(referral)) {
                throw new DomainException("referral " + referral.getReferralNumber() + " is no longer valid");
            }
            scheduleAcceptedOffer(offer, ts, a);
            mappers.activityLog.insert(entry);
            return n;
        }));
        reg.activityLog().add(entry);
        forgetOfferSession(ts);
        currentPending = null;
        pendingList = List.of();
        pendingProposedSlots.clear();
        return "Appointment " + number + " confirmed.\n  " + a.details();
    }

    // rejection: Requested -> Cancelled (not deleted), any held slot freed, the follow-up link kept, logged
    public String rejectPendingAppointment() {
        Appointment a = requirePending();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "reject pending appointment", "Appointment",
                a.getPatient());
        // a reserved request is rejected only if it still holds the slot this program knows; a slot chosen
        // for a follow-up on this screen is not stored, so the stored row must have none
        TimeSlot storedSlot = a.hasReservedSlot() ? a.getTimeSlot() : null;
        persist(() -> db.inTransaction(c -> {
            if (!mappers.appointments.rejectPending(a, storedSlot)) {
                throw notPending();
            }
            mappers.activityLog.insert(entry);
            return null;
        }));
        a.reject();
        reg.activityLog().add(entry);
        currentPending = null;
        pendingList = List.of();
        pendingProposedSlots.clear();
        return "The request for " + a.getPatient().getFullName() + " (" + a.getServiceType().getName()
                + ") is CANCELLED." + (storedSlot == null ? "" : " Slot " + storedSlot.getId() + " is free again.");
    }

    // leaves the selected request without a decision; nothing is stored. Only a slot chosen on this screen
    // (in memory, for a request without a stored slot) is released. A slot a stored request reserved in the
    // database is NEVER released here (Task 11): Appointment.releaseSlot() keeps it, and it is checked here too.
    public void cancelPendingSelection() {
        if (currentPending != null && !currentPending.hasReservedSlot()) {
            currentPending.releaseSlot();
        }
        currentPending = null;
        pendingProposedSlots.clear();
    }

    public Appointment getCurrentPending() {
        return currentPending;
    }

    private Appointment requirePending() {
        requireAdministrative("confirm pending appointments");
        if (currentPending == null) {
            throw new DomainException("select a pending appointment request first");
        }
        currentPending.checkPendingRequest();
        return currentPending;
    }

    private static DomainException notPending() {
        return new DomainException("this appointment request was already confirmed or rejected in another session");
    }

    // the preferred time frame, from today on
    private static LocalDate[] pendingRange(Appointment a) {
        LocalDate[] range = a.preferredDates();
        if (range == null) {
            throw new DomainException("the request has no preferred date range (" + a.getPreferredTimeFrame() + ")");
        }
        if (range[1].isBefore(SystemDate.today())) {
            throw new DomainException("the preferred time frame " + a.getPreferredTimeFrame()
                    + " is over; reject the request");
        }
        LocalDate from = range[0].isBefore(SystemDate.today()) ? SystemDate.today() : range[0];
        return new LocalDate[]{from, range[1]};
    }

    private static void checkInRange(Appointment a, TimeSlot ts) {
        LocalDate[] range = pendingRange(a);
        if (ts.getDate().isBefore(range[0]) || ts.getDate().isAfter(range[1])) {
            throw new DomainException("slot " + ts.getId() + " (" + ts.getDate() + ") is outside the preferred time frame "
                    + a.getPreferredTimeFrame());
        }
    }

    private static String pendingDetails(Appointment a) {
        ServiceType st = a.getServiceType();
        return "Request: " + a.pendingDescription()
                + "\n  Service: " + st.getId() + " " + st.getName() + " (" + st.getDurationMinutes() + " min"
                + (st.isRequiresReferral() ? ", referral required" : "") + ")"
                + "\n  Preferred time frame: " + a.getPreferredTimeFrame()
                + "\n  Status: " + a.getStatus()
                + (a.hasReservedSlot() ? "\n  Reserved slot: " + a.getTimeSlot().getId() + " " + a.getDate() + " "
                        + a.getStartTime() + "-" + a.getEndTime() + " with " + a.getProfessional().getProfession() + " "
                        + a.getProfessional().getFullName() + " (" + a.getTimeSlot().getLocation().getName() + ")"
                        + (a.getReferral() == null ? "" : "\n  Referral: " + a.getReferral().getReferralNumber())
                        + "\n  This slot is already reserved for this request: confirm it or reject the request."
                        : "");
    }

    // a request that reserved its slot is confirmed or rejected as it is; no other slot is chosen for it
    private static void refuseIfReserved(Appointment a) {
        if (a.hasReservedSlot()) {
            throw new DomainException("this request already holds slot " + a.getTimeSlot().getId()
                    + "; confirm the reserved slot or reject the request");
        }
    }

    // Case A (Task 11): confirmation of a request that reserved its slot when it was submitted. Inside ONE
    // transaction: the stored row must still be this pending request on the same slot (ownership check,
    // never the plain "is the slot occupied" check, which would see the request itself), no other
    // appointment may hold the slot, the stored allocations must be the ones in memory, the requirements
    // unchanged, each allocated resource still within capacity without counting the request twice, the
    // referral still Open or Scheduled. Then the next A-number and Requested -> Confirmed on the same row
    // (no allocation is inserted again), referral Scheduled, log entry.
    private String confirmReservedRequest(Appointment a) {
        TimeSlot ts = a.getTimeSlot();
        Referral referral = a.getReferral();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "confirm pending appointment", "Appointment",
                a.getPatient());
        String number = persist(() -> db.inTransaction(c -> {
            if (!mappers.appointments.isReservedRequestUnchanged(a)) {
                throw new DomainException("this appointment request was confirmed, rejected or changed in another "
                        + "session; the data was reloaded");
            }
            // a held slot is never offered (offers are made on free slots); an offer on it means the data changed
            if (!mappers.timeSlots.exists(ts) || ts.getOffer() != null || mappers.waitingList.offerOf(ts) != null) {
                throw new DomainException("slot " + ts.getId() + " is no longer available; reject the request");
            }
            Set<Long> inMemory = new HashSet<>();
            for (Resource r : a.getResources()) {
                inMemory.add(r.getDbId());
            }
            if (!mappers.appointments.allocatedResourceIds(a).equals(inMemory)) {
                throw new DomainException("the resources of this request were changed in another session; the data "
                        + "was reloaded");
            }
            checkRequirementsUnchanged(a.getServiceType());
            for (Resource r : a.getResources()) {
                int need = a.getServiceType().getQuantityNeeded(r);
                if (mappers.appointments.quantityInUse(r, ts, a) + need > mappers.appointments.quantity(r)) {
                    throw new DomainException("slot " + ts.getId() + " is no longer available (" + r.getName()
                            + " is fully used at that time); reject the request");
                }
            }
            if (referral != null && !mappers.referrals.isActive(referral)) {
                throw new DomainException("referral " + referral.getReferralNumber() + " is no longer valid");
            }
            String n = reg.appointments().nextAppointmentNumber(mappers.appointments.highestNumber());
            a.confirm(n);
            if (!mappers.appointments.confirmReservedRequest(a)) {
                throw notPending();
            }
            if (referral != null && !mappers.referrals.markScheduled(referral)) {
                throw new DomainException("referral " + referral.getReferralNumber() + " is no longer valid");
            }
            mappers.activityLog.insert(entry);
            return n;
        }));
        reg.activityLog().add(entry);
        currentPending = null;
        pendingList = List.of();
        pendingProposedSlots.clear();
        return "Appointment " + number + " confirmed (the reserved slot was kept).\n  " + a.details();
    }

    // ============================================================================================
    // Phase 3c: Cancel and Reschedule Appointment, waiting list, telephone offers, resources
    // ============================================================================================

    // what cancelAppointment and confirmReschedule return: the appointment, the slot it freed (null if
    // none) and the Waiting entries eligible for that slot, ranked as CO29 says
    public record FreedSlot(Appointment appointment, TimeSlot freedSlot, List<WaitingListEntry> eligible) {}

    // ------------- lookups for staff -------------

    // the requested, confirmed or arrived appointments of a patient that have a number, by date
    public List<Appointment> getActiveAppointmentsOf(String patientId) {
        requireAdministrative("manage appointments");
        Patient p = patientId == null ? null : reg.patients().find(patientId);
        if (p == null) {
            throw new DomainException("no patient with id " + patientId);
        }
        List<Appointment> result = new ArrayList<>();
        for (Appointment a : reg.appointments().getConfirmed()) {
            if (a.getPatient() == p && a.isActive()) {
                result.add(a);
            }
        }
        result.sort((x, y) -> x.getDate().equals(y.getDate()) ? x.getStartTime().compareTo(y.getStartTime())
                : x.getDate().compareTo(y.getDate()));
        return result;
    }

    // ------------- CO29 Cancel Appointment (+ Identify Eligible Waitlisted Patients) -------------

    // the appointment becomes Cancelled (kept, with its number, referral, consultation link and resource
    // allocations as history); its slot is freed; the log entry is stored in the same transaction.
    // Returns the freed slot and the eligible Waiting entries, ranked.
    public FreedSlot cancelAppointment(String appointmentNumber) {
        requireAdministrative("cancel appointments");
        Appointment a = appointmentNumber == null ? null : reg.appointments().find(appointmentNumber);
        if (a == null) {
            throw new DomainException("no appointment with number " + (appointmentNumber == null ? "" : appointmentNumber.trim()));
        }
        if (!a.isActive()) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is " + a.getStatus()
                    + "; only a requested, confirmed or arrived appointment can be cancelled");
        }
        if (a.getConsultation() != null) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " has a consultation; it cannot be cancelled");
        }
        AppointmentStatus expected = a.getStatus();
        TimeSlot slot = a.getTimeSlot();
        ServiceType st = a.getServiceType();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "cancel appointment", "Appointment", a.getPatient());
        List<Long> storedEligible = persist(() -> db.inTransaction(c -> {
            if (mappers.appointments.hasConsultation(a)) {
                throw new DomainException("appointment " + a.getAppointmentNumber() + " has a consultation; it cannot be cancelled");
            }
            if (!mappers.appointments.cancel(a, expected, slot)) {
                throw changedElsewhere("appointment " + a.getAppointmentNumber());
            }
            mappers.activityLog.insert(entry);
            return slot == null ? List.<Long>of() : mappers.waitingList.eligibleIds(slot, st);
        }));
        a.cancel();
        reg.activityLog().add(entry);
        if (currentReschedule == a) {
            cancelReschedule();
        }
        return freed(a, slot, st, storedEligible);
    }

    // after a slot was freed: remembers it for the offers of this session and ranks the eligible entries.
    // If the stored ranking differs from this program's (another program changed the waiting list), the
    // registries are reloaded first, so the list shown is the stored one.
    private FreedSlot freed(Appointment a, TimeSlot slot, ServiceType st, List<Long> storedEligible) {
        if (slot == null) {
            return new FreedSlot(a, null, List.of());
        }
        String slotKey = key(slot.getId());
        freedSlots.put(slotKey, st.getId());
        unansweredOffers.remove(slotKey);
        List<WaitingListEntry> eligible = reg.waitingList().eligibleFor(slot, st);
        if (!ids(eligible).equals(storedEligible)) {
            String number = a.getAppointmentNumber();
            reloadAfterCommit();
            a = reg.appointments().find(number);
            slot = reg.timeSlots().find(slotKey);
            eligible = reg.waitingList().eligibleFor(slot, reg.serviceTypes().find(st.getId()));
        }
        return new FreedSlot(a, slot, eligible);
    }

    private static List<Long> ids(List<WaitingListEntry> entries) {
        return entries.stream().map(WaitingListEntry::getDbId).toList();
    }

    private static DomainException changedElsewhere(String what) {
        return new DomainException(what + " was changed in another session; nothing was changed here and the data "
                + "was reloaded");
    }

    // ------------- Reschedule Appointment (use case; no numbered contract) -------------

    // selects a Confirmed appointment to move; returns its details
    public String startReschedule(String appointmentNumber) {
        requireAdministrative("reschedule appointments");
        cancelReschedule();
        Appointment a = appointmentNumber == null ? null : reg.appointments().find(appointmentNumber);
        if (a == null) {
            throw new DomainException("no appointment with number " + (appointmentNumber == null ? "" : appointmentNumber.trim()));
        }
        if (a.getStatus() != AppointmentStatus.CONFIRMED) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is " + a.getStatus()
                    + "; only a confirmed appointment can be rescheduled");
        }
        currentReschedule = a;
        return a.details();
    }

    // the slots the appointment can move to, between fromDate and toDate: bookable for its service (CO21,
    // the appointment's own resource use not counted), not its current slot, not offered to a waiting
    // list patient, with a professional who provides the service and whom the referral (if any) covers
    public List<TimeSlot> searchRescheduleSlots(LocalDate fromDate, LocalDate toDate) {
        Appointment a = requireReschedule();
        rescheduleProposedSlots.clear();
        rescheduleSlot = null;
        if (fromDate == null || toDate == null) {
            throw new DomainException("give the from and to dates");
        }
        if (fromDate.isAfter(toDate)) {
            throw new DomainException("the from date is after the to date");
        }
        ServiceType st = a.getServiceType();
        List<TimeSlot> slots = new ArrayList<>();
        for (HealthcareProfessional hp : st.getProviders()) {
            for (TimeSlot ts : hp.getBookableSlots(fromDate, toDate, st, a)) {
                if (ts != a.getTimeSlot() && ts.getOffer() == null && referralCovers(a, hp)) {
                    slots.add(ts);
                }
            }
        }
        slots.sort(TimeSlots.BY_DATE_AND_TIME);
        if (slots.isEmpty()) {
            throw new DomainException("no slots available for " + st.getName() + " from " + fromDate + " to " + toDate);
        }
        for (TimeSlot ts : slots) {
            rescheduleProposedSlots.add(key(ts.getId()));
        }
        return slots;
    }

    // chooses one of the proposed slots (checked again); returns what will change
    public String selectRescheduleSlot(String slotId) {
        Appointment a = requireReschedule();
        TimeSlot ts = slotId == null ? null : reg.timeSlots().find(slotId);
        if (ts == null) {
            throw new DomainException("no time slot with id " + slotId);
        }
        if (!rescheduleProposedSlots.contains(key(ts.getId()))) {
            throw new DomainException("slot " + ts.getId() + " is not in the proposed list; search the slots for the "
                    + "new dates first");
        }
        checkRescheduleTarget(a, ts);
        rescheduleSlot = ts;
        return "Move appointment " + a.getAppointmentNumber() + " (" + a.getServiceType().getName() + ")"
                + "\n  from: " + a.getTimeSlot()
                + "\n  to:   " + ts;
    }

    // moves the appointment in one transaction: the stored appointment must still be Confirmed on its old
    // slot and the new slot still free, not offered, with the same resource requirements and enough
    // capacity; the referral must still be active. The same row keeps its number; the old slot is freed,
    // the new one occupied, the allocations replaced and the move logged. Returns the freed old slot with
    // the eligible waiting list entries (same matching rules as CO29).
    public FreedSlot confirmReschedule() {
        Appointment a = requireReschedule();
        TimeSlot ts = rescheduleSlot;
        if (ts == null) {
            throw new DomainException("select the new time slot first");
        }
        checkRescheduleTarget(a, ts);
        TimeSlot old = a.getTimeSlot();
        ServiceType st = a.getServiceType();
        Referral referral = a.getReferral();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "reschedule appointment", "Appointment", a.getPatient());
        List<Long> storedEligible = persist(() -> db.inTransaction(c -> {
            if (!mappers.timeSlots.exists(ts) || mappers.appointments.isSlotOccupied(ts) || mappers.waitingList.offerOf(ts) != null) {
                throw new DomainException("slot " + ts.getId() + " is no longer available; the appointment was not moved");
            }
            checkRequirementsUnchanged(st);
            for (ResourceRequirement rr : st.getRequirements()) {
                Resource r = rr.getResource();
                if (mappers.appointments.quantityInUse(r, ts, a) + rr.getQuantityNeeded() > mappers.appointments.quantity(r)) {
                    throw new DomainException("slot " + ts.getId() + " is no longer available (" + r.getName()
                            + " is fully used at that time); the appointment was not moved");
                }
            }
            if (referral != null && !mappers.referrals.isActive(referral)) {
                throw new DomainException("referral " + referral.getReferralNumber() + " is no longer valid; "
                        + "the appointment was not moved");
            }
            a.moveTo(ts);
            if (!mappers.appointments.reschedule(a, old)) {
                throw changedElsewhere("appointment " + a.getAppointmentNumber());
            }
            mappers.activityLog.insert(entry);
            return mappers.waitingList.eligibleIds(old, st);
        }));
        reg.activityLog().add(entry);
        currentReschedule = null;
        rescheduleProposedSlots.clear();
        rescheduleSlot = null;
        forgetOfferSession(ts);
        return freed(a, old, st, storedEligible);
    }

    // leaves the reschedule workflow; nothing was changed
    public void cancelReschedule() {
        currentReschedule = null;
        rescheduleProposedSlots.clear();
        rescheduleSlot = null;
    }

    public Appointment getCurrentReschedule() {
        return currentReschedule;
    }

    private Appointment requireReschedule() {
        requireAdministrative("reschedule appointments");
        if (currentReschedule == null) {
            throw new DomainException("select the appointment to reschedule first");
        }
        if (currentReschedule.getStatus() != AppointmentStatus.CONFIRMED) {
            Appointment a = currentReschedule;
            cancelReschedule();
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is " + a.getStatus()
                    + "; only a confirmed appointment can be rescheduled");
        }
        return currentReschedule;
    }

    // the CO4 rules for the new slot (the appointment's own slot and resource use do not count)
    private void checkRescheduleTarget(Appointment a, TimeSlot ts) {
        HealthcareProfessional hp = ts.getProfessional();
        if (ts == a.getTimeSlot()) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is already in slot " + ts.getId());
        }
        if (!hp.provides(a.getServiceType())) {
            throw new DomainException(hp.getFullName() + " does not provide " + a.getServiceType().getName());
        }
        if (ts.getOffer() != null || !ts.isBookable(a.getServiceType(), a)) {
            throw new DomainException("slot " + ts.getId() + " is no longer available");
        }
        if (!referralCovers(a, hp)) {
            throw new DomainException(a.getReferral() == null
                    ? a.getServiceType().getName() + " requires a referral and appointment " + a.getAppointmentNumber() + " has none"
                    : "referral " + a.getReferral().getReferralNumber() + " does not cover " + hp.getFullName()
                    + "; choose a slot of a professional it covers");
        }
    }

    // the appointment's referral still allows hp: active and requesting the service's specialty or hp.
    // Without a referral, only a service that requires none.
    private static boolean referralCovers(Appointment a, HealthcareProfessional hp) {
        Referral r = a.getReferral();
        if (r == null) {
            return !a.getServiceType().isRequiresReferral();
        }
        return r.isActive() && (r.getRequestedProfessional() == hp
                || (r.getRequestedSpecialty() != null && r.getRequestedSpecialty() == a.getServiceType().getSpecialty()));
    }

    // ------------- CO28 Request Waiting List Placement, CO20 addToWaitingList -------------

    // CO28: a Patient account (only for its own patient; the priority is then Routine) or Administrative
    // Staff (who give the priority) place a patient on the waiting list. Ids may be blank when not given:
    // professional by HP code or licence, specialty by name or code, service type by id. At least a
    // professional, a specialty or both dates. The entry and its log entry are saved in one transaction.
    public WaitingListEntry requestWaitingListPlacement(String patientId, String professionalId, String specialtyId,
                                                        String serviceTypeId, LocalDate fromDate, LocalDate toDate,
                                                        String reason, Priority priority) {
        checkUsable();
        Role role = currentUser.role();
        Patient p = patientId == null || patientId.isBlank() ? null : reg.patients().find(patientId.trim());
        if (role == Role.PATIENT) {
            if (p == null || currentUser.getPerson() != p) {
                throw new DomainException("access denied: a patient account can request a waiting list placement only "
                        + "for its own patient");
            }
            if (priority != null && priority != Priority.ROUTINE) {
                throw new DomainException("only administrative staff set the priority; a patient's request is ROUTINE");
            }
            priority = Priority.ROUTINE;
        } else if (!role.isAdministrative()) {
            throw new DomainException("access denied: a " + role + " account cannot request a waiting list placement");
        } else {
            if (p == null) {
                throw new DomainException("no patient with id " + (patientId == null ? "" : patientId.trim()));
            }
            if (priority == null) {
                throw new DomainException("the priority is required (URGENT, HIGH or ROUTINE)");
            }
        }
        HealthcareProfessional hp = blank(professionalId) ? null : waitlistProfessional(professionalId);
        MedicalSpecialty ms = null;
        if (!blank(specialtyId)) {
            ms = findSpecialtyByNameOrCode(specialtyId);
            if (ms == null) {
                throw new DomainException("no specialty " + specialtyId.trim());
            }
        }
        ServiceType st = null;
        if (!blank(serviceTypeId)) {
            st = reg.serviceTypes().find(serviceTypeId);
            if (st == null) {
                throw new DomainException("no service type with id " + serviceTypeId.trim());
            }
        }
        if (hp != null && st != null && !hp.provides(st)) {
            throw new DomainException(hp.getFullName() + " does not provide " + st.getName());
        }
        if (toDate != null && toDate.isBefore(SystemDate.today())) {
            throw new DomainException("the date range ends on " + toDate + ", which is past");
        }
        return saveEntry(WaitingListEntry.request(p, currentUser, hp, ms, st, fromDate, toDate, reason, priority,
                SystemDate.now()));
    }

    // CO20 (UC1 7a): the booking underway found no slot; the patient is placed on the waiting list for its
    // service, the service's specialty and the requested dates (and a professional who provides the
    // service, if given). The unfinished booking is then discarded: no appointment, no number.
    public WaitingListEntry addToWaitingList(String reason, Priority priority, String professionalId) {
        requireAdministrative("add patients to the waiting list");
        Appointment a = requireBooking();
        if (a.getServiceType() == null || !noSlotsFound) {
            throw new DomainException("a patient is added to the waiting list from a booking only when no slot was "
                    + "found for the requested service and dates");
        }
        ServiceType st = a.getServiceType();
        HealthcareProfessional hp = blank(professionalId) ? null : waitlistProfessional(professionalId);
        if (hp != null && !hp.provides(st)) {
            throw new DomainException(hp.getFullName() + " does not provide " + st.getName());
        }
        LocalDate[] range = a.preferredDates();
        WaitingListEntry w = WaitingListEntry.request(a.getPatient(), currentUser, hp, st.getSpecialty(), st,
                range[0], range[1], reason, priority, SystemDate.now());
        saveEntry(w);
        cancelBooking();
        noSlotsFound = false;
        return w;
    }

    private WaitingListEntry saveEntry(WaitingListEntry w) {
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "add to waiting list", "WaitingListEntry",
                w.getPatient());
        persist(() -> db.inTransaction(c -> {
            mappers.waitingList.insert(w);
            mappers.activityLog.insert(entry);
            return null;
        }));
        reg.waitingList().register(w);
        reg.activityLog().add(entry);
        return w;
    }

    private HealthcareProfessional waitlistProfessional(String professionalId) {
        HealthcareProfessional hp = reg.professionals().find(professionalId.trim());
        if (hp == null) {
            throw new DomainException("no clinic professional with id " + professionalId.trim());
        }
        return hp;
    }

    // ------------- viewing the waiting list -------------

    // staff: the Waiting and Offered entries (or every entry, with its history), ranked
    public List<WaitingListEntry> getWaitingList(boolean includeClosed) {
        requireAdministrative("view the waiting list");
        if (!includeClosed) {
            return reg.waitingList().active();
        }
        return reg.waitingList().getAll().stream().sorted(WaitingList.RANKING).toList();
    }

    // a patient's entries: staff, or the patient's own account
    public List<WaitingListEntry> getWaitingListOf(String patientId) {
        checkUsable();
        Patient p = patientId == null ? null : reg.patients().find(patientId.trim());
        if (currentUser.role() == Role.PATIENT) {
            if (p == null || currentUser.getPerson() != p) {
                throw new DomainException("access denied: a patient account sees only its own waiting list entries");
            }
        } else {
            requireAdministrative("view the waiting list");
            if (p == null) {
                throw new DomainException("no patient with id " + patientId);
            }
        }
        return reg.waitingList().forPatient(p);
    }

    // the Waiting entries eligible for a free slot, ranked (CO29 rules; the requested service must be the
    // one whose appointment freed the slot in this session, or else one that the slot can serve)
    public List<WaitingListEntry> getEligibleEntries(String slotId) {
        requireAdministrative("offer appointments");
        TimeSlot ts = requireSlot(slotId);
        return reg.waitingList().eligibleFor(ts, freedService(ts));
    }

    // true if slotId was freed by a cancellation or a reschedule in this session and not booked again since
    // (the CO30 precondition)
    public boolean isFreedInThisSession(String slotId) {
        requireAdministrative("offer appointments");
        return freedSlots.containsKey(key(requireSlot(slotId).getId()));
    }

    // the slots freed by a cancellation or a reschedule in this session that are still free (CO30 candidates)
    public List<TimeSlot> getFreedSlots() {
        requireAdministrative("offer appointments");
        List<TimeSlot> slots = new ArrayList<>();
        for (String code : freedSlots.keySet()) {
            TimeSlot ts = reg.timeSlots().find(code);
            if (ts != null && ts.isAvailable() && ts.getOccupant() == null) {
                slots.add(ts);
            }
        }
        slots.sort(TimeSlots.BY_DATE_AND_TIME);
        return slots;
    }

    // ids of the entries that did not answer an offer of this slot in this session (CO30 (G) skips them)
    public Set<Long> getUnansweredEntries(String slotId) {
        requireAdministrative("offer appointments");
        return Set.copyOf(unansweredOffers.getOrDefault(key(requireSlot(slotId).getId()), Set.of()));
    }

    // ------------- CO30-CO34 telephone offers and waiting list administration -------------

    // CO30: the next eligible entry gets the free slot: Waiting -> Offered, the slot held for that patient
    // (it stays available, CO21 rule 2). Precondition (CO30): the slot was freed by cancelAppointment() or,
    // as the Task 6 extension, by confirmReschedule(), in this session (freedSlots); an ordinary free slot
    // is refused. Rechecked in the database: the slot is free and not offered, the entry is still Waiting,
    // and the stored ranking puts it next. Answering an existing offer (UC1, CO31-CO33) needs no session.
    public String offerAppointment(long entryId, String slotId) {
        requireAdministrative("offer appointments");
        TimeSlot ts = requireSlot(slotId);
        WaitingListEntry w = requireEntry(entryId);
        if (ts.getDate().isBefore(SystemDate.today())) {
            throw new DomainException("slot " + ts.getId() + " is in the past");
        }
        if (!ts.isAvailable() || ts.getOccupant() != null) {
            throw new DomainException("slot " + ts.getId() + " is not free");
        }
        if (ts.getOffer() != null) {
            throw new DomainException("slot " + ts.getId() + " is already offered to waiting list entry "
                    + ts.getOffer().getDbId() + " (" + ts.getOffer().getPatient().getFullName() + ")");
        }
        w.checkStatus(WaitingListEntry.Status.WAITING, "offered a slot");
        ServiceType freedService = freedService(ts);
        if (!w.matches(ts, freedService)) {
            throw new DomainException("waiting list entry " + entryId + " does not match slot " + ts.getId()
                    + " (wants " + w.criteria() + ")");
        }
        Set<Long> skipped = unansweredOffers.getOrDefault(key(ts.getId()), Set.of());
        if (skipped.contains(entryId)) {
            throw new DomainException("waiting list entry " + entryId + " did not answer an offer of slot " + ts.getId()
                    + " in this session; offer it to the next eligible patient");
        }
        WaitingListEntry next = reg.waitingList().nextToOffer(ts, freedService, skipped);
        if (next != w) {
            throw new DomainException("waiting list entry " + entryId + " is not next for slot " + ts.getId()
                    + ": entry " + next.getDbId() + " (" + next.getPatient().getFullName() + ", " + next.getPriority()
                    + ") ranks first");
        }
        if (!freedSlots.containsKey(key(ts.getId()))) {
            throw new DomainException("slot " + ts.getId() + " was not freed by a cancellation or a reschedule in this "
                    + "session; only such a slot can be offered to a waiting list patient (CO30)");
        }
        persist(() -> db.inTransaction(c -> {
            if (!mappers.timeSlots.exists(ts) || mappers.appointments.isSlotOccupied(ts)) {
                throw new DomainException("slot " + ts.getId() + " is no longer free");
            }
            if (mappers.waitingList.offerOf(ts) != null) {
                throw new DomainException("slot " + ts.getId() + " was already offered in another session");
            }
            Long storedNext = null;
            for (long id : mappers.waitingList.eligibleIds(ts, freedService)) {
                if (!skipped.contains(id)) {
                    storedNext = id;
                    break;
                }
            }
            if (storedNext == null || storedNext != entryId) {
                throw changedElsewhere("the waiting list");
            }
            if (!mappers.waitingList.markOffered(w, ts)) {
                throw changedElsewhere("waiting list entry " + entryId);
            }
            return null;
        }));
        w.offer(ts);
        return "Slot " + ts.getId() + " (" + ts.getDate() + " " + ts.getStartTime() + ") is offered to "
                + w.getPatient().getFullName() + " (entry " + entryId + "). If the patient accepts, book it with option 5.";
    }

    // CO31: the patient declined: Offered -> OfferDeclined, the slot released (no log entry: CO31 has none)
    public String declineOffer(long entryId) {
        requireAdministrative("record offer answers");
        WaitingListEntry w = requireEntry(entryId);
        w.checkStatus(WaitingListEntry.Status.OFFERED, "declined");
        TimeSlot ts = w.getOfferedSlot();
        persist(() -> db.inTransaction(c -> {
            if (!mappers.waitingList.markDeclined(w, ts)) {
                throw changedElsewhere("waiting list entry " + entryId);
            }
            return null;
        }));
        w.decline();
        return "Entry " + entryId + " (" + w.getPatient().getFullName() + ") declined slot " + ts.getId()
                + "; the slot is free to offer to the next eligible patient.";
    }

    // CO32: the patient could not be reached: Offered -> Waiting, the slot released, logged. That entry is
    // not offered the same slot again in this session (CO30 (G)).
    public String recordOfferNotAnswered(long entryId) {
        requireAdministrative("record offer answers");
        WaitingListEntry w = requireEntry(entryId);
        w.checkStatus(WaitingListEntry.Status.OFFERED, "recorded as not answered");
        TimeSlot ts = w.getOfferedSlot();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "offer not answered", "WaitingListEntry", w.getPatient());
        persist(() -> db.inTransaction(c -> {
            if (!mappers.waitingList.markNotAnswered(w, ts)) {
                throw changedElsewhere("waiting list entry " + entryId);
            }
            mappers.activityLog.insert(entry);
            return null;
        }));
        w.notAnswered();
        reg.activityLog().add(entry);
        unansweredOffers.computeIfAbsent(key(ts.getId()), k -> new LinkedHashSet<>()).add(entryId);
        return "Entry " + entryId + " (" + w.getPatient().getFullName() + ") did not answer; it is WAITING again and "
                + "slot " + ts.getId() + " can be offered to the next eligible patient.";
    }

    // CO33: any entry that is not Scheduled or Removed becomes Removed (an offer is released), logged
    public String removeFromWaitingList(long entryId) {
        requireAdministrative("remove waiting list entries");
        WaitingListEntry w = requireEntry(entryId);
        if (w.getStatus() == WaitingListEntry.Status.SCHEDULED || w.getStatus() == WaitingListEntry.Status.REMOVED) {
            throw new DomainException("waiting list entry " + entryId + " is " + w.getStatus() + " and cannot be removed");
        }
        WaitingListEntry.Status expected = w.getStatus();
        TimeSlot offered = w.getOfferedSlot();
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "remove from waiting list", "WaitingListEntry",
                w.getPatient());
        persist(() -> db.inTransaction(c -> {
            if (!mappers.waitingList.markRemoved(w, expected, offered)) {
                throw changedElsewhere("waiting list entry " + entryId);
            }
            mappers.activityLog.insert(entry);
            return null;
        }));
        w.remove();
        reg.activityLog().add(entry);
        return "Entry " + entryId + " (" + w.getPatient().getFullName() + ") is REMOVED"
                + (offered == null ? "." : "; slot " + offered.getId() + " is no longer offered to this patient.");
    }

    // CO34: a Waiting entry's priority, logged; the ranking changes at once
    public String updateWaitingListPriority(long entryId, Priority priority) {
        requireAdministrative("change waiting list priorities");
        WaitingListEntry w = requireEntry(entryId);
        if (priority == null) {
            throw new DomainException("the priority must be URGENT, HIGH or ROUTINE");
        }
        w.checkStatus(WaitingListEntry.Status.WAITING, "given a new priority");
        ActivityLogEntry entry = reg.activityLog().newEntry(currentUser, "update waiting list priority", "WaitingListEntry",
                w.getPatient());
        persist(() -> db.inTransaction(c -> {
            if (!mappers.waitingList.updatePriority(w, priority)) {
                throw changedElsewhere("waiting list entry " + entryId);
            }
            mappers.activityLog.insert(entry);
            return null;
        }));
        w.changePriority(priority);
        reg.activityLog().add(entry);
        return "Entry " + entryId + " (" + w.getPatient().getFullName() + ") now has priority " + priority + ".";
    }

    private WaitingListEntry requireEntry(long entryId) {
        WaitingListEntry w = reg.waitingList().find(entryId);
        if (w == null) {
            throw new DomainException("no waiting list entry " + entryId);
        }
        return w;
    }

    private TimeSlot requireSlot(String slotId) {
        TimeSlot ts = slotId == null || slotId.isBlank() ? null : reg.timeSlots().find(slotId.trim());
        if (ts == null) {
            throw new DomainException("no time slot with id " + (slotId == null ? "" : slotId.trim()));
        }
        return ts;
    }

    // the service whose appointment freed ts in this session, or null
    private ServiceType freedService(TimeSlot ts) {
        String code = freedSlots.get(key(ts.getId()));
        return code == null ? null : reg.serviceTypes().find(code);
    }

    // the slot is booked again: the offer session for it is over
    private void forgetOfferSession(TimeSlot ts) {
        if (ts != null) {
            freedSlots.remove(key(ts.getId()));
            unansweredOffers.remove(key(ts.getId()));
        }
    }

    // ------------- CO35 addResource, CO36 defineResourceRequirement (Clinic Administrator) -------------

    // CO35: a new resource. Name unique (ignoring case), type, quantity > 0; a location only for a room or
    // equipment (D-13: a human role is not tied to a place). No log entry: CO35 has none.
    public Resource addResource(String name, ResourceType type, int quantity, String locationName) {
        requireClinicAdministrator("add resources");
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) {
            throw new DomainException("the resource name is required");
        }
        if (n.length() > 60) {
            throw new DomainException("a resource name has at most 60 characters");
        }
        if (reg.resources().find(n) != null) {
            throw new DomainException("a resource named " + reg.resources().find(n).getName() + " already exists");
        }
        if (type == null) {
            throw new DomainException("the type is required (ROOM, EQUIPMENT or HUMAN_ROLE)");
        }
        if (quantity <= 0) {
            throw new DomainException("the quantity must be at least 1");
        }
        ClinicLocation location = null;
        if (!blank(locationName)) {
            if (type == ResourceType.HUMAN_ROLE) {
                throw new DomainException("a human role is not tied to a clinic location; leave the location empty");
            }
            location = reg.locations().find(locationName.trim());
            if (location == null) {
                throw new DomainException("no clinic location " + locationName.trim());
            }
        }
        Resource r = new Resource(n, type, quantity, location);
        persist(() -> db.inTransaction(c -> {
            if (mappers.resources.nameExists(n)) {
                throw new DomainException("a resource named " + n + " was added in another session");
            }
            mappers.resources.insert(r);
            return null;
        }));
        reg.resources().register(r);
        return r;
    }

    // CO36: st requires quantityNeeded of the resource (a new requirement, or the existing one changed).
    // 0 < quantityNeeded <= the resource's quantity, and (D-09) the change must not overload the resource
    // for appointments already booked: checked on the stored bookings inside the transaction. On a refusal
    // nothing changes, in the database or in memory.
    public String defineResourceRequirement(String serviceTypeId, String resourceName, int quantityNeeded) {
        requireClinicAdministrator("define resource requirements");
        ServiceType st = serviceTypeId == null || serviceTypeId.isBlank() ? null : reg.serviceTypes().find(serviceTypeId);
        if (st == null) {
            throw new DomainException("no service type with id " + (serviceTypeId == null ? "" : serviceTypeId.trim()));
        }
        Resource r = reg.resources().find(resourceName);
        if (r == null) {
            throw new DomainException("no resource named " + (resourceName == null ? "" : resourceName.trim()));
        }
        if (quantityNeeded <= 0) {
            throw new DomainException("the quantity needed must be at least 1");
        }
        if (quantityNeeded > r.getQuantity()) {
            throw new DomainException("the quantity needed (" + quantityNeeded + ") is more than the " + r.getQuantity()
                    + " " + r.getName() + " the clinic has");
        }
        int before = st.getQuantityNeeded(r);
        persist(() -> db.inTransaction(c -> {
            if (quantityNeeded > mappers.appointments.quantity(r)) {
                throw changedElsewhere("resource " + r.getName());
            }
            if (mappers.serviceTypes.wouldOverload(st, r, quantityNeeded)) {
                throw new DomainException(st.getName() + " cannot need " + quantityNeeded + " " + r.getName() + ": "
                        + "appointments already booked at the same time would need more than the " + r.getQuantity()
                        + " available. The requirement is unchanged" + (before == 0 ? " (none)." : " (" + before + ")."));
            }
            mappers.serviceTypes.defineRequirement(st, r, quantityNeeded);
            return null;
        }));
        st.setRequirement(r, quantityNeeded);
        return st.getId() + " " + st.getName() + " now needs " + quantityNeeded + " x " + r.getName()
                + (before == 0 ? " (new requirement)." : " (was " + before + ").");
    }

    // resources and the requirements of each service (staff and the clinic administrator)
    public List<Resource> getResources() {
        requireAdministrative("view resources");
        return reg.resources().getAll();
    }

    private void requireClinicAdministrator(String operation) {
        checkUsable();
        if (currentUser.role() != Role.CLINIC_ADMINISTRATOR) {
            throw new DomainException("access denied: only a clinic administrator can " + operation);
        }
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

    // ------------- iCal export (Administrative Staff, p03.iter3.pdf "iCal Integration") -------------

    // Exports the booked appointments of the selection (a clinic professional, a patient or a referral
    // type) from fromDate (null = SystemDate.today()) to an .ics file (blank path = DEFAULT_CALENDAR_FILE).
    // Read only: the identifiers are checked and the appointments read in ONE read-only database snapshot
    // (BEGIN DEFERRED, no write lock), so the export shows what is stored now, even if another program
    // cancelled, moved or confirmed appointments since this one loaded its data. Nothing is changed or
    // logged (no contract asks for a log entry). Cancelled and unscheduled appointments are left out;
    // events carry no patient data (CalendarEvent). The CalendarGateway writes the file; an existing file
    // is replaced only if overwrite is true.
    public CalendarExport exportCalendar(CalendarExportSelection selection, LocalDate fromDate, String outputPath,
                                         boolean overwrite) {
        requireAdministrative("export appointments to a calendar");
        if (selection == null) {
            throw new DomainException("choose a professional, a patient or a referral type");
        }
        LocalDate from = fromDate == null ? SystemDate.today() : fromDate;
        Path file = calendarPath(outputPath);
        List<CalendarEvent> events = db.inReadTransaction(c -> {
            checkCalendarSelection(selection);
            return mappers.appointments.findCalendarEvents(selection, from);
        });
        try {
            calendarGateway.export(events, file, overwrite);
        } catch (CalendarExportException e) {
            throw new DomainException(e.getMessage() + "; no calendar was exported");
        }
        return new CalendarExport(events.size(), from, selection.describe(), file.toAbsolutePath().normalize());
    }

    // true if the export destination already exists (the menu then asks before replacing it)
    public boolean calendarFileExists(String outputPath) {
        requireAdministrative("export appointments to a calendar");
        return calendarGateway.exists(calendarPath(outputPath));
    }

    public CalendarGateway getCalendarGateway() {
        return calendarGateway;
    }

    // another gateway implementation (for example one built on a calendar library)
    public void setCalendarGateway(CalendarGateway gateway) {
        if (gateway == null) {
            throw new IllegalArgumentException("a calendar gateway is required");
        }
        calendarGateway = gateway;
    }

    private Path calendarPath(String outputPath) {
        String p = outputPath == null || outputPath.isBlank() ? DEFAULT_CALENDAR_FILE : outputPath.trim();
        try {
            return Path.of(p);
        } catch (InvalidPathException e) {
            throw new DomainException("invalid file name " + p + " (" + e.getReason() + ")");
        }
    }

    // the identifiers must exist in the database now; a professional must practise at the clinic
    private void checkCalendarSelection(CalendarExportSelection selection) {
        switch (selection.getMode()) {
            case PROFESSIONAL -> {
                Boolean external = mappers.professionals.isExternal(selection.getId());
                if (external == null) {
                    throw new DomainException("no healthcare professional with id " + selection.getId());
                }
                if (external) {
                    throw new DomainException(selection.getId() + " is an external physician; only the calendar of "
                            + "a clinic professional can be exported");
                }
            }
            case PATIENT -> {
                if (!mappers.patients.exists(selection.getId())) {
                    throw new DomainException("no patient with id " + selection.getId());
                }
            }
            case REFERRAL_TYPE -> {
                // INTERNAL or EXTERNAL, checked by the type
            }
        }
    }

    // the unfinished work of this session (nothing of it is stored, except an underway consultation,
    // which stays in the database and can be resumed)
    private void clearWorkflows() {
        cancelBooking();
        cancelAppointmentRequest();
        currentAvailability = null;
        arrivalPatient = null;
        currentConsultation = null;
        currentReferral = null;
        cancelPendingSelection();
        pendingList = List.of();
        cancelReschedule();
        noSlotsFound = false;
        freedSlots.clear();
        unansweredOffers.clear();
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
        Referral draft = currentReferral;
        currentAppointment = null;
        currentRequest = null;
        requestProposedSlots.clear();
        requestNoSlots = false;
        currentAvailability = null;
        proposedSlots.clear();
        arrivalPatient = null;
        currentConsultation = null;
        currentReferral = null;
        currentPending = null;
        pendingList = List.of();
        pendingProposedSlots.clear();
        currentReschedule = null;
        rescheduleProposedSlots.clear();
        rescheduleSlot = null;
        noSlotsFound = false;
        try {
            Registries fresh = loader.load();
            currentUser = findUser(fresh, username);
            reg = fresh;
            // UC3: a draft that failed to be submitted is kept, rebuilt on the fresh objects, to be corrected
            currentReferral = draft == null ? null : rebuildDraft(draft, fresh);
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

    // after a COMMIT whose result shows that another program changed the data: reload the registries
    // (nothing of this program is lost: its own change is stored)
    private void reloadAfterCommit() {
        RuntimeException marker = new PersistenceException("reload after commit");
        recover(marker);
        if (broken) {
            throw marker;
        }
    }

    // the draft again, on the reloaded registries, as a Draft without number; null if its patient or
    // issuer is gone
    private Referral rebuildDraft(Referral old, Registries fresh) {
        Patient p = fresh.patients().find(old.getPatient().getPatientId());
        HealthcareProfessional issuer = fresh.professionals().find(old.getIssuedBy().getId());
        if (p == null || issuer == null || issuer != currentUser.getProfessional() || !issuer.practisesAtClinic()) {
            return null;
        }
        Referral r = Referral.draft(p, issuer, old.getDateIssued());
        if (old.getRequestedSpecialty() != null) {
            MedicalSpecialty ms = fresh.specialties().find(old.getRequestedSpecialty().getName());
            if (ms != null) {
                r.setRequestedSpecialty(ms);
            }
        }
        if (old.getRequestedProfessional() != null) {
            HealthcareProfessional hp = fresh.professionals().find(old.getRequestedProfessional().getId());
            if (hp != null && hp.practisesAtClinic()) {
                r.setRequestedProfessional(hp);
            }
        }
        if (old.getClinicalReason() != null && old.getPriority() != null) {
            r.enterDetails(old.getClinicalReason(), old.getPriority());
        }
        return r;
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

    public List<MedicalSpecialty> getSpecialties() {
        return reg.specialties().getAll();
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
