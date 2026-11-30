package ats.domain;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
//referral class for the domain model, it concerns a Patient and request a medical specialty or professional to see the patient, it has a status and a date of creation
public class Referral extends DomainObject {

    private final String referralNumber;
    private final LocalDate dateIssued;
    private final String clinicalReason;
    private ReferralStatus status = ReferralStatus.OPEN; 
    private final Patient patient;                       
    private final MedicalSpecialty requestedSpecialty; 
    private final HealthcareProfessional requestedProfessional;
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

    // a complete referral, with its referring professional and priority (UC3 will create these in Phase 3b)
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

       boolean active = status == ReferralStatus.OPEN || status == ReferralStatus.SCHEDULED;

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