package ats.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

// WaitingListEntry of the domain model (Request Waiting List Placement, CO20, CO28-CO34).
// The patient waits for a requested professional, specialty, service type and/or date range; staff
// offer a freed slot by phone (Offered), and the entry ends Scheduled (booked through UC1),
// OfferDeclined or Removed. Entries are never deleted: they are the waiting list's history.
// The stable identifier is the database id (entryId in CO30-CO34, D-11); a new entry has none until saved.
public class WaitingListEntry extends DomainObject {

    // the schema's statuses (waiting_list_entries.status)
    public enum Status { WAITING, OFFERED, OFFER_DECLINED, SCHEDULED, REMOVED }

    private final Patient patient;                         // Concerns
    private final UserAccount addedBy;                     // Added-by
    private final HealthcareProfessional requestedProfessional;   // 0..1
    private final MedicalSpecialty requestedSpecialty;     // 0..1
    private final ServiceType requestedServiceType;        // 0..1
    private final LocalDate fromDate;                      // 0..1, with toDate
    private final LocalDate toDate;
    private final String reason;
    private Priority priority;
    private final LocalDateTime dateRequested;
    private Status status;
    private TimeSlot offeredSlot;                          // Is-offered 0..1, exactly while Offered
    private Appointment appointment;                       // Results-in 0..1, exactly when Scheduled

    private WaitingListEntry(Patient patient, UserAccount addedBy, HealthcareProfessional hp, MedicalSpecialty ms,
                             ServiceType st, LocalDate from, LocalDate to, String reason, Priority priority,
                             LocalDateTime dateRequested, Status status) {
        this.patient = patient;
        this.addedBy = addedBy;
        this.requestedProfessional = hp;
        this.requestedSpecialty = ms;
        this.requestedServiceType = st;
        this.fromDate = from;
        this.toDate = to;
        this.reason = reason;
        this.priority = priority;
        this.dateRequested = dateRequested;
        this.status = status;
    }

    // CO20 / CO28: a new entry with status Waiting, requested now. At least a professional, a specialty or
    // a complete date range; the dates in order; a reason and a priority.
    public static WaitingListEntry request(Patient patient, UserAccount addedBy, HealthcareProfessional hp,
                                           MedicalSpecialty ms, ServiceType st, LocalDate from, LocalDate to,
                                           String reason, Priority priority, LocalDateTime now) {
        if (patient == null || addedBy == null) {
            throw new DomainException("the patient and the account adding the entry are required");
        }
        if ((from == null) != (to == null)) {
            throw new DomainException("give both dates of the date range, or neither");
        }
        if (hp == null && ms == null && from == null) {
            throw new DomainException("give at least a professional, a specialty or a date range");
        }
        if (from != null && from.isAfter(to)) {
            throw new DomainException("the from date " + from + " is after the to date " + to);
        }
        if (reason == null || reason.isBlank()) {
            throw new DomainException("the reason is required");
        }
        if (priority == null) {
            throw new DomainException("the priority is required (URGENT, HIGH or ROUTINE)");
        }
        return new WaitingListEntry(patient, addedBy, hp, ms, st, from, to, reason.trim(), priority,
                now.truncatedTo(ChronoUnit.SECONDS), Status.WAITING);
    }

    // reconstitution of a stored row: no rule runs again, nothing is offered, scheduled or logged.
    // An Offered entry gets its slot back (the slot stays reserved for this patient after a restart).
    public static WaitingListEntry restore(Patient patient, UserAccount addedBy, HealthcareProfessional hp,
                                           MedicalSpecialty ms, ServiceType st, LocalDate from, LocalDate to,
                                           String reason, Priority priority, LocalDateTime dateRequested,
                                           Status status, TimeSlot offeredSlot, Appointment appointment) {
        WaitingListEntry w = new WaitingListEntry(patient, addedBy, hp, ms, st, from, to, reason, priority,
                dateRequested, status);
        if ((status == Status.OFFERED) != (offeredSlot != null)) {
            throw new DomainException("a waiting list entry holds an offered slot exactly while it is OFFERED");
        }
        if ((status == Status.SCHEDULED) != (appointment != null)) {
            throw new DomainException("a waiting list entry has an appointment exactly when it is SCHEDULED");
        }
        if (offeredSlot != null) {
            if (offeredSlot.getOffer() != null) {
                throw new DomainException("time slot " + offeredSlot.getId() + " is offered to two waiting list entries");
            }
            w.offeredSlot = offeredSlot;
            offeredSlot.setOffer(w);
        }
        w.appointment = appointment;
        return w;
    }

    // ------------------------------------------------------------------ eligibility (CO29, CO30)

    // the entry is Waiting and its criteria match the slot. freedService is the service of the appointment
    // whose cancellation (or rescheduling) freed ts (CO29: a requested service must be that one); when it
    // is not known, a requested service must be one the slot's professional provides and that fits the slot.
    public boolean isEligibleFor(TimeSlot ts, ServiceType freedService) {
        return status == Status.WAITING && matches(ts, freedService);
    }

    public boolean matches(TimeSlot ts, ServiceType freedService) {
        HealthcareProfessional hp = ts.getProfessional();
        if (requestedProfessional != null && requestedProfessional != hp) {
            return false;
        }
        if (requestedSpecialty != null && !hp.specializesIn(requestedSpecialty)) {
            return false;
        }
        if (requestedServiceType != null) {
            if (freedService != null ? requestedServiceType != freedService
                    : !hp.provides(requestedServiceType) || ts.getDurationMinutes() < requestedServiceType.getDurationMinutes()) {
                return false;
            }
        }
        return fromDate == null || (!ts.getDate().isBefore(fromDate) && !ts.getDate().isAfter(toDate));
    }

    // 0 for Urgent, 1 for High, 2 for Routine (never the alphabetical order of the names)
    public int priorityRank() {
        return switch (priority) {
            case URGENT -> 0;
            case HIGH -> 1;
            case ROUTINE -> 2;
        };
    }

    // ------------------------------------------------------------------ transitions

    // CO30: Waiting -> Offered, holding ts for this patient (ts keeps isAvailable = true, CO21 rule 2)
    public void offer(TimeSlot ts) {
        checkStatus(Status.WAITING, "offered a slot");
        if (ts.getOffer() != null) {
            throw new DomainException("time slot " + ts.getId() + " is already offered to another waiting list entry");
        }
        if (!ts.isAvailable()) {
            throw new DomainException("time slot " + ts.getId() + " is not free");
        }
        offeredSlot = ts;
        ts.setOffer(this);
        status = Status.OFFERED;
    }

    // CO5: the patient accepted the offer and the appointment is confirmed: Offered -> Scheduled
    public void accept(Appointment a) {
        checkStatus(Status.OFFERED, "scheduled");
        releaseOffer();
        appointment = a;
        status = Status.SCHEDULED;
    }

    // CO31: Offered -> OfferDeclined, the slot is released (the entry is kept)
    public void decline() {
        checkStatus(Status.OFFERED, "declined");
        releaseOffer();
        status = Status.OFFER_DECLINED;
    }

    // CO32: Offered -> Waiting, the slot is released
    public void notAnswered() {
        checkStatus(Status.OFFERED, "recorded as not answered");
        releaseOffer();
        status = Status.WAITING;
    }

    // CO33: any status but Scheduled or Removed -> Removed; an offer is released
    public void remove() {
        if (status == Status.SCHEDULED || status == Status.REMOVED) {
            throw new DomainException("waiting list entry " + idText() + " is " + status + " and cannot be removed");
        }
        releaseOffer();
        status = Status.REMOVED;
    }

    // CO34: only a Waiting entry changes priority
    public void changePriority(Priority newPriority) {
        if (newPriority == null) {
            throw new DomainException("the priority must be URGENT, HIGH or ROUTINE");
        }
        checkStatus(Status.WAITING, "given a new priority");
        priority = newPriority;
    }

    // the status this entry must have, or a DomainException that names the current one
    public void checkStatus(Status expected, String action) {
        if (status != expected) {
            throw new DomainException("waiting list entry " + idText() + " is " + status + ", not " + expected
                    + ", so it cannot be " + action);
        }
    }

    private void releaseOffer() {
        if (offeredSlot != null) {
            if (offeredSlot.getOffer() == this) {
                offeredSlot.clearOffer();
            }
            offeredSlot = null;
        }
    }

    // ------------------------------------------------------------------ reading

    public boolean concerns(Patient p) {
        return patient == p;
    }

    public boolean isActive() {
        return status == Status.WAITING || status == Status.OFFERED;
    }

    private String idText() {
        return getDbId() == null ? "(new)" : String.valueOf(getDbId());
    }

    // one line for the waiting list screens (no referral or clinical record content)
    public String describe() {
        StringBuilder s = new StringBuilder();
        s.append("Entry ").append(idText()).append("  ").append(patient.getPatientId()).append(' ')
                .append(patient.getFullName()).append(", ").append(priority).append(", ").append(status);
        if (offeredSlot != null) {
            s.append(" (slot ").append(offeredSlot.getId()).append(')');
        }
        if (appointment != null) {
            s.append(" (appointment ").append(appointment.getAppointmentNumber()).append(')');
        }
        s.append("\n      wants: ").append(criteria())
                .append("\n      reason: ").append(reason)
                .append(", requested ").append(dateRequested).append(" by ").append(addedBy.getUsername());
        return s.toString();
    }

    public String criteria() {
        StringBuilder s = new StringBuilder();
        if (requestedProfessional != null) {
            s.append(requestedProfessional.getId()).append(' ').append(requestedProfessional.getFullName()).append("; ");
        }
        if (requestedSpecialty != null) {
            s.append(requestedSpecialty.getName()).append("; ");
        }
        if (requestedServiceType != null) {
            s.append(requestedServiceType.getId()).append(' ').append(requestedServiceType.getName()).append("; ");
        }
        if (fromDate != null) {
            s.append(fromDate).append(" to ").append(toDate).append("; ");
        }
        return s.length() == 0 ? "-" : s.substring(0, s.length() - 2);
    }

    public Patient getPatient() { return patient; }
    public UserAccount getAddedBy() { return addedBy; }
    public HealthcareProfessional getRequestedProfessional() { return requestedProfessional; }
    public MedicalSpecialty getRequestedSpecialty() { return requestedSpecialty; }
    public ServiceType getRequestedServiceType() { return requestedServiceType; }
    public LocalDate getFromDate() { return fromDate; }
    public LocalDate getToDate() { return toDate; }
    public String getReason() { return reason; }
    public Priority getPriority() { return priority; }
    public LocalDateTime getDateRequested() { return dateRequested; }
    public Status getStatus() { return status; }
    public TimeSlot getOfferedSlot() { return offeredSlot; }
    public Appointment getAppointment() { return appointment; }
}
