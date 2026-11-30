package ats.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

// a consultation of UC2 (Consultation Conducted-during Appointment, ClinicalRecord Contains Consultation).
// It is underway while endTime is null (consultations.end_time). Prescriptions (CO11) are excluded
// from Iteration III.
public class Consultation extends DomainObject {

    private final ClinicalRecord clinicalRecord;
    private final Appointment appointment;
    private final LocalDate date;
    private final LocalTime startTime;
    private LocalTime endTime;
    private String observations;
    private String treatmentRecommendations;
    private String followUpRequirements;
    private final List<Diagnosis> diagnoses = new ArrayList<>();
    private final List<Appointment> followUps = new ArrayList<>();

    // created by ClinicalRecord.newConsultation (CO7)
    Consultation(ClinicalRecord clinicalRecord, Appointment appointment, LocalDate date, LocalTime startTime) {
        if (date == null || startTime == null) {
            throw new DomainException("a consultation needs a date and a start time");
        }
        this.clinicalRecord = clinicalRecord;
        this.appointment = appointment;
        this.date = date;
        this.startTime = startTime;
    }

    // reconstitution of a stored consultation: no rule runs, nothing is logged, nothing is created.
    // The loader adds it to its record (ClinicalRecord.add) and adds the stored diagnoses.
    public static Consultation restore(ClinicalRecord record, Appointment appointment, LocalDate date, LocalTime startTime,
                                       LocalTime endTime, String observations, String treatment, String followUp) {
        Consultation c = new Consultation(record, appointment, date, startTime);
        c.endTime = endTime;
        c.observations = observations;
        c.treatmentRecommendations = treatment;
        c.followUpRequirements = followUp;
        return c;
    }

    public ClinicalRecord getClinicalRecord() {
        return clinicalRecord;
    }

    public Appointment getAppointment() {
        return appointment;
    }

    public Patient getPatient() {
        return clinicalRecord.getPatient();
    }

    public LocalDate getDate() {
        return date;
    }

    public LocalTime getStartTime() {
        return startTime;
    }

    public LocalTime getEndTime() {
        return endTime;
    }

    public String getObservations() {
        return observations;
    }

    public String getTreatmentRecommendations() {
        return treatmentRecommendations;
    }

    public String getFollowUpRequirements() {
        return followUpRequirements;
    }

    public List<Diagnosis> getDiagnoses() {
        return diagnoses;
    }

    // follow-up appointments requested during this consultation (Requests-follow-up, CO12)
    public List<Appointment> getFollowUps() {
        return followUps;
    }

    public boolean isUnderway() {
        return endTime == null;
    }

    public void checkUnderway() {
        if (!isUnderway()) {
            throw new DomainException("the consultation for appointment " + appointment.getAppointmentNumber()
                    + " is already completed");
        }
    }

    // CO8: observations replace the earlier ones
    public void setObservations(String text) {
        checkUnderway();
        observations = requireText(text, "observations");
    }

    // CO10, after the save: the values now stored in the database. A field the user left blank kept
    // its stored value, which another program may have changed, so both fields are taken from the row.
    public void syncRecommendations(String storedTreatment, String storedFollowUp) {
        checkUnderway();
        treatmentRecommendations = storedTreatment;
        followUpRequirements = storedFollowUp;
    }

    // CO9: a new diagnosis for this consultation; it is added with addDiagnosis once it is saved
    public Diagnosis newDiagnosis(String code, String description) {
        checkUnderway();
        return new Diagnosis(this, code, description);
    }

    // a saved or loaded diagnosis
    public void addDiagnosis(Diagnosis d) {
        if (d.getConsultation() != this) {
            throw new DomainException("diagnosis belongs to another consultation");
        }
        if (!diagnoses.contains(d)) {
            diagnoses.add(d);
        }
    }

    // a saved or loaded follow-up request
    public void addFollowUp(Appointment followUp) {
        if (followUp.getFollowUpOf() != this) {
            throw new DomainException("appointment is not a follow-up of this consultation");
        }
        if (!followUps.contains(followUp)) {
            followUps.add(followUp);
        }
    }

    // CO13 precondition (G): observations, a treatment recommendation, a follow-up requirement or
    // at least one diagnosis. No category, and in particular no diagnosis, is required.
    public boolean hasClinicalEntry() {
        return observations != null || treatmentRecommendations != null || followUpRequirements != null
                || !diagnoses.isEmpty();
    }

    // the checks of CO13, before anything is saved
    public void checkCanEnd() {
        checkUnderway();
        if (!hasClinicalEntry()) {
            throw new DomainException("at least one clinical entry is required (observations, a diagnosis, "
                    + "a treatment recommendation or a follow-up requirement)");
        }
    }

    // CO13: the consultation ends at endTime and its appointment is completed, with optional notes
    public void end(LocalTime end, String additionalNotes) {
        checkCanEnd();
        endTime = end.isBefore(startTime) ? startTime : end;
        appointment.complete(additionalNotes);
    }

    // the end time CO13 will store (never before the start)
    public LocalTime endTimeFor(LocalTime now) {
        return now.isBefore(startTime) ? startTime : now;
    }

    // the clinical content; only shown to an authorized professional
    public String summary() {
        StringBuilder s = new StringBuilder();
        s.append("Consultation of ").append(date).append(' ').append(startTime)
                .append(endTime == null ? " (underway)" : "-" + endTime);
        s.append("\n    Observations: ").append(orDash(observations));
        s.append("\n    Diagnoses:");
        if (diagnoses.isEmpty()) {
            s.append(" -");
        }
        for (Diagnosis d : diagnoses) {
            s.append("\n      ").append(d);
        }
        s.append("\n    Treatment recommendations: ").append(orDash(treatmentRecommendations));
        s.append("\n    Follow-up requirements: ").append(orDash(followUpRequirements));
        for (Appointment fa : followUps) {
            s.append("\n    Follow-up requested: ").append(fa.getServiceType().getName()).append(", ")
                    .append(fa.getPreferredTimeFrame()).append(" (").append(fa.getStatus()).append(')');
        }
        if (appointment.getAdditionalNotes() != null) {
            s.append("\n    Additional notes: ").append(appointment.getAdditionalNotes().replace("\n", "\n      "));
        }
        return s.toString();
    }

    static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static String requireText(String text, String what) {
        String t = blankToNull(text);
        if (t == null) {
            throw new DomainException("the " + what + " are empty");
        }
        return t;
    }

    private static String orDash(String text) {
        return text == null ? "-" : text.replace("\n", "\n      ");
    }
}
