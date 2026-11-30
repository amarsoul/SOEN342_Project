package ats.controller;

import ats.domain.Appointment;
import ats.domain.Priority;
import ats.domain.Referral;
import ats.domain.ReferralStatus;
import java.time.LocalDate;
import java.util.List;

// A referral as a listing returns it: what scheduling staff need (number, patient, request, priority,
// status, referring professional, appointments), and the clinical reason only when the current user may
// read it; otherwise clinicalReason is null and the description leaves it out. The controller builds it,
// so a listing never hands the clinical reason to a user who may not see it.
public record ReferralView(String referralNumber, String patientId, String patientName, String request,
                           Priority priority, ReferralStatus status, String referredBy,
                           boolean referredByExternalPhysician, String recordedBy, LocalDate dateIssued,
                           List<String> appointments, String clinicalReason, String description) {

    static ReferralView of(Referral r, boolean withClinicalReason) {
        List<String> used = r.getAppointments().stream().map(ReferralView::appointmentText).toList();
        return new ReferralView(r.getReferralNumber(), r.getPatient().getPatientId(), r.getPatient().getFullName(),
                r.requestText(), r.getPriority(), r.getStatus(),
                r.getIssuedBy() == null ? null : r.getIssuedBy().getFullName(),
                r.getIssuedBy() != null && r.getIssuedBy().isExternal(),
                r.getRecordedBy() == null ? null : r.getRecordedBy().getUsername(), r.getDateIssued(), used,
                withClinicalReason ? r.getClinicalReason() : null, r.describe(withClinicalReason));
    }

    public boolean showsClinicalReason() {
        return clinicalReason != null;
    }

    private static String appointmentText(Appointment a) {
        return a.getAppointmentNumber() + " (" + a.getDate() + ", " + a.getStatus() + ")";
    }
}
