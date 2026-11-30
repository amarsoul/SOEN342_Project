package ats.domain;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
//referral class for the domain model, it concerns a Patient and request a medical specialty or professional to see the patient, it has a status and a date of creation
public class Referral extends DomainObject {

    private String referralNumber;                      // set when submitted (CO18) or recorded
    private final LocalDate dateIssued;
    private String clinicalReason;
    private ReferralStatus status = ReferralStatus.OPEN; 
    private final Patient patient;                       
    private MedicalSpecialty requestedSpecialty; 
    private HealthcareProfessional requestedProfessional;
    private final List<Appointment> appointments = new ArrayList<>();
    // Issued-by (OCL rule 2), Recorded-by (external referrals) and priority, needed to store a referral.
    // They stay null for a referral made with the Iteration II constructor; such a referral cannot be saved.
    private HealthcareProfessional issuedBy;
    private UserAccount recordedBy;
    private Priority priority;

public Referral(String referralNumber, LocalDate dateIssued, String clinicalReason, Patient patient, MedicalSpecialty requestedSpecialty, HealthcareProfessional requestedProfessional) {
        this.referralNumber = referralNumber;
        this.dateIssued = dateIssued;
        this.clinicalReason = clinicalReason;
        this.patient = patient;
        this.requestedSpecialty = requestedSpecialty;
        this.requestedProfessional = requestedProfessional;
    }

    // a complete referral, with its referring professional and priority (UC3 and Record External Referral
    // build theirs with draft / received and submit)
    public Referral(String referralNumber, LocalDate dateIssued, String clinicalReason, Patient patient,
                    MedicalSpecialty requestedSpecialty, HealthcareProfessional requestedProfessional,
                    HealthcareProfessional issuedBy, UserAccount recordedBy, Priority priority) {
        this(referralNumber, dateIssued, clinicalReason, patient, requestedSpecialty, requestedProfessional);
        this.issuedBy = issuedBy;
        this.recordedBy = recordedBy;
        this.priority = priority;
    }

    // reconstitution of a stored referral: keeps its number and status, consumes no counter
    public static Referral restore(String referralNumber, LocalDate dateIssued, String clinicalReason, Patient patient,
                                   MedicalSpecialty requestedSpecialty, HealthcareProfessional requestedProfessional,
                                   HealthcareProfessional issuedBy, UserAccount recordedBy, Priority priority,
                                   ReferralStatus status) {
        Referral r = new Referral(referralNumber, dateIssued, clinicalReason, patient, requestedSpecialty,
                requestedProfessional, issuedBy, recordedBy, priority);
        r.status = status;
        return r;
    }

    // CO14: a Draft referral issued by a clinic professional for p, dated today. It has no number and is
    // not stored until it is submitted (CO18); cancelReferral (CO19) simply forgets it.
    public static Referral draft(Patient p, HealthcareProfessional issuedBy, LocalDate dateIssued) {
        if (issuedBy == null || !issuedBy.practisesAtClinic()) {
            throw new DomainException("only a healthcare professional practising at the clinic can issue a referral");
        }
        Referral r = new Referral(null, dateIssued, null, p, null, null, issuedBy, null, null);
        r.status = ReferralStatus.DRAFT;
        return r;
    }

    // Record External Referral: a referral already issued by an external physician and transcribed by
    // staff (recordedBy). It is a Draft until it is saved with its number (submit), like a UC3 referral.
    public static Referral received(Patient p, HealthcareProfessional externalPhysician, UserAccount recordedBy,
                                    MedicalSpecialty ms, HealthcareProfessional hp, String clinicalReason,
                                    Priority priority, LocalDate dateIssued) {
        if (externalPhysician == null || !externalPhysician.isExternal()) {
            throw new DomainException("the referring physician of an external referral must be an external physician");
        }
        if (recordedBy == null) {
            throw new DomainException("the staff member who records the referral is required");
        }
        Referral r = new Referral(null, dateIssued, null, p, null, null, externalPhysician, recordedBy, null);
        r.status = ReferralStatus.DRAFT;
        if (ms != null) {
            r.setRequestedSpecialty(ms);
        }
        if (hp != null) {
            r.setRequestedProfessional(hp);
        }
        r.enterDetails(clinicalReason, priority);
        return r;
    }

    // CO15 (the specialty is checked by the controller: offered at a clinic location)
    public void setRequestedSpecialty(MedicalSpecialty ms) {
        checkDraft();
        if (ms == null) {
            throw new DomainException("the requested specialty is required");
        }
        requestedSpecialty = ms;
    }

    // CO16: a clinic professional who practises at a clinic location
    public void setRequestedProfessional(HealthcareProfessional hp) {
        checkDraft();
        if (hp == null || !hp.practisesAtClinic()) {
            throw new DomainException("the requested professional must practise at the clinic");
        }
        requestedProfessional = hp;
    }

    // CO17
    public void enterDetails(String reason, Priority p) {
        checkDraft();
        if (reason == null || reason.isBlank()) {
            throw new DomainException("the clinical reason is required");
        }
        if (p == null) {
            throw new DomainException("the priority is required (URGENT, HIGH or ROUTINE)");
        }
        clinicalReason = reason.strip();
        priority = p;
    }

    // CO18 6a: what is still missing before the referral can be submitted, or null
    public String missingInformation() {
        List<String> missing = new ArrayList<>();
        if (issuedBy == null) {
            missing.add("the referring professional");
        }
        if (requestedSpecialty == null && requestedProfessional == null) {
            missing.add("a requested specialty or professional");
        }
        if (clinicalReason == null || clinicalReason.isBlank()) {
            missing.add("the clinical reason");
        }
        if (priority == null) {
            missing.add("the priority");
        }
        if (dateIssued == null) {
            missing.add("the date issued");
        }
        return missing.isEmpty() ? null : "the referral is incomplete: " + String.join(", ", missing) + " missing";
    }

    // CO18 (and Record External Referral): Draft -> Open with its unique number
    public void submit(String number) {
        checkDraft();
        String missing = missingInformation();
        if (missing != null) {
            throw new DomainException(missing);
        }
        referralNumber = number;
        status = ReferralStatus.OPEN;
    }

    public boolean isDraft() {
        return status == ReferralStatus.DRAFT;
    }

    // Open or Scheduled: usable for a booking (CO4) and counted by the UC3 6b warning
    public boolean isActive() {
        return status == ReferralStatus.OPEN || status == ReferralStatus.SCHEDULED;
    }

    // UC3 6b: an active referral of the same patient for the same specialty (or the same professional)
    public boolean isSimilarActiveReferral(Referral draft) {
        return this != draft && isActive() && patient == draft.patient
                && ((draft.requestedSpecialty != null && requestedSpecialty == draft.requestedSpecialty)
                    || (draft.requestedProfessional != null && requestedProfessional == draft.requestedProfessional));
    }

    private void checkDraft() {
        if (status != ReferralStatus.DRAFT) {
            throw new DomainException("referral " + referralNumber + " is " + status + ", not a draft");
        }
    }

    // what the menus show: number, patient, request, priority, clinical reason, referring professional, status
    public String describe() {
        return describe(true);
    }

    // the same without the clinical reason, for users who may not read it (referral listings)
    public String describe(boolean withClinicalReason) {
        return (referralNumber == null ? "(draft)" : referralNumber) + "  " + patient.getPatientId() + " "
                + patient.getFullName() + " -> " + requestText()
                + ", priority " + (priority == null ? "-" : priority)
                + (withClinicalReason ? ", reason: " + (clinicalReason == null ? "-" : clinicalReason) : "")
                + ", referred by " + (issuedBy == null ? "-" : (issuedBy.isExternal() ? "external physician " : "")
                        + issuedBy.getFullName())
                + (recordedBy == null ? "" : ", recorded by " + recordedBy.getUsername())
                + ", issued " + dateIssued + ", " + status;
    }

    public String requestText() {
        if (requestedSpecialty == null && requestedProfessional == null) {
            return "-";
        }
        return (requestedSpecialty == null ? "" : requestedSpecialty.getName())
                + (requestedSpecialty != null && requestedProfessional != null ? ", " : "")
                + (requestedProfessional == null ? "" : requestedProfessional.getId() + " "
                        + requestedProfessional.getFullName());
    }

    public HealthcareProfessional getIssuedBy() {
        return issuedBy;
    }

    public UserAccount getRecordedBy() {
        return recordedBy;
    }

    public Priority getPriority() {
        return priority;
    }

    public List<Appointment> getAppointments() {
        return appointments;
    }

    public String getReferralNumber() {
        return referralNumber;
    }

    public LocalDate getDateIssued() {
        return dateIssued;
    }

    public String getClinicalReason() {
        return clinicalReason;
    }

    public ReferralStatus getStatus() {
        return status;
    }

    public void setStatus(ReferralStatus status) {
        this.status = status;
    }

    public Patient getPatient() {
        return patient;
    }

    public MedicalSpecialty getRequestedSpecialty() {
        return requestedSpecialty;
    }

    public HealthcareProfessional getRequestedProfessional() {
        return requestedProfessional;
    }

    public void addAppointment(Appointment a) {
        if (!appointments.contains(a)) {
            appointments.add(a);
        }
    }

    public void removeAppointment(Appointment a) {
        appointments.remove(a);
    }
   // valid for a service and a professional
    public boolean isValidFor(MedicalSpecialty ms, HealthcareProfessional hp) {

       boolean active = isActive();

        boolean sameSpecialty = requestedSpecialty != null && requestedSpecialty == ms;

        boolean sameProfessional = requestedProfessional != null && requestedProfessional == hp;

        return active && (sameSpecialty || sameProfessional);
    }

    // the referral becomes scheduled when an appointment is created for the patient 
    public void markScheduled() {
         status = ReferralStatus.SCHEDULED;
      
        }

        @Override
    public String toString() {
        return referralNumber + "  " + patient.getFullName() + " -> "
        + (requestedSpecialty != null ? requestedSpecialty.getName() : "")
        + (requestedProfessional != null ? " " + requestedProfessional.getFullName() : "")
        + " (" + status + ", " + dateIssued + ")";
    }
}