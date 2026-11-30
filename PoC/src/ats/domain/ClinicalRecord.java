package ats.domain;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

// the clinical record of a patient (Patient Has ClinicalRecord 1..1, ClinicalRecord Contains Consultation).
// It is opened with the patient (PatientMapper writes its row); there is never a second one.
public class ClinicalRecord extends DomainObject {

    private final String recordNumber;
    private final Patient patient;
    private final LocalDate dateOpened;
    private final List<Consultation> consultations = new ArrayList<>();

    // also links the record to its patient
    public ClinicalRecord(String recordNumber, Patient patient, LocalDate dateOpened) {
        if (recordNumber == null || recordNumber.isBlank() || patient == null || dateOpened == null) {
            throw new DomainException("a clinical record needs a number, a patient and a date");
        }
        this.recordNumber = recordNumber;
        this.patient = patient;
        this.dateOpened = dateOpened;
        patient.attachClinicalRecord(this);
    }

    public String getRecordNumber() {
        return recordNumber;
    }

    public Patient getPatient() {
        return patient;
    }

    public LocalDate getDateOpened() {
        return dateOpened;
    }

    public List<Consultation> getConsultations() {
        return consultations;
    }

    // CO7 (By Creator): a new underway consultation for a. It is NOT added to the record yet:
    // Console adds it with add() once it is saved, so a failed save leaves nothing behind.
    public Consultation newConsultation(Appointment a, LocalDate date, LocalTime startTime) {
        if (a.getPatient() != patient) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " is not for " + patient.getPatientId());
        }
        if (a.getConsultation() != null) {
            throw new DomainException("appointment " + a.getAppointmentNumber() + " already has a consultation");
        }
        return new Consultation(this, a, date, startTime);
    }

    // a saved or loaded consultation joins the record and its appointment (Contains, Conducted-during)
    public void add(Consultation c) {
        if (c.getClinicalRecord() != this) {
            throw new DomainException("consultation belongs to another clinical record");
        }
        if (consultations.contains(c)) {
            return;
        }
        c.getAppointment().attachConsultation(c);
        consultations.add(c);
    }

    // completed consultations, oldest first (the history shown by CO7)
    public List<Consultation> getHistory() {
        List<Consultation> done = new ArrayList<>();
        for (Consultation c : consultations) {
            if (!c.isUnderway()) {
                done.add(c);
            }
        }
        done.sort((x, y) -> {
            int d = x.getDate().compareTo(y.getDate());
            return d != 0 ? d : x.getStartTime().compareTo(y.getStartTime());
        });
        return done;
    }
}
