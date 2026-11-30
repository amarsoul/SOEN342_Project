package ats.persistence;

import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.Consultation;
import ats.domain.HealthcareProfessional;
import ats.domain.Patient;
import ats.domain.Referral;
import ats.domain.Resource;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import ats.domain.UserAccount;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

// appointments (+ appointment_resources) <-> Appointment.
// Iteration III columns: arrival_time (Register Patient Arrival), additional_notes (CO13, D-04) and
// follow_up_of_consultation_id (CO12). Updates name only the columns they change, and only from the
// expected status, so a change made by another program is never overwritten.
public class AppointmentMapper extends Mapper {

    public AppointmentMapper(Database db) {
        super(db);
    }

    // CO5: the appointment and the resources allocated to it. UNIQUE(time_slot_id) is the final
    // guard against a double booking.
    public void insert(Appointment a) {
        String what = "appointment " + (a.getAppointmentNumber() == null ? "(requested)" : a.getAppointmentNumber());
        long id = insert(what,
                "INSERT INTO appointments(appointment_number, status, patient_id, booked_by_user_id, service_type_id, "
                        + "professional_id, time_slot_id, referral_id, preferred_time_frame, appointment_date, start_time, "
                        + "end_time, arrival_time, additional_notes, follow_up_of_consultation_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                a.getAppointmentNumber(), a.getStatus(), id(a.getPatient(), "patient"), id(a.getBookedBy(), "user account"),
                id(a.getServiceType(), "service type"), idOrNull(a.getProfessional(), "professional"),
                idOrNull(a.getTimeSlot(), "time slot"), idOrNull(a.getReferral(), "referral"), a.getPreferredTimeFrame(),
                a.getDate(), a.getStartTime(), a.getEndTime(), a.getArrivalTime(), a.getAdditionalNotes(),
                idOrNull(a.getFollowUpOf(), "consultation"));
        a.assignDbId(id);
        for (Resource r : a.getResources()) {
            execute("allocate " + r.getName() + " to " + what,
                    "INSERT INTO appointment_resources(appointment_id, resource_id) VALUES (?, ?)", id, id(r, r.getName()));
        }
    }

    public Map<Long, Appointment> loadAll(Map<Long, Patient> patients, Map<Long, UserAccount> users,
                                          Map<Long, ServiceType> serviceTypes, Map<Long, HealthcareProfessional> professionals,
                                          Map<Long, TimeSlot> slots, Map<Long, Referral> referrals) {
        Map<Long, Appointment> result = new LinkedHashMap<>();
        query("load the appointments", "SELECT id, appointment_number, status, patient_id, booked_by_user_id, "
                + "service_type_id, professional_id, time_slot_id, referral_id, preferred_time_frame, appointment_date, "
                + "start_time, end_time, arrival_time, additional_notes FROM appointments ORDER BY id", r -> {
            Appointment a = Appointment.restore(r.getString("appointment_number"),
                    enumValue(AppointmentStatus.class, r.getString("status"), "appointment status"),
                    resolve(patients, r.getLong("patient_id"), "patient"),
                    resolve(users, r.getLong("booked_by_user_id"), "user account"),
                    resolve(serviceTypes, r.getLong("service_type_id"), "service type"),
                    resolveOrNull(professionals, r, "professional_id", "professional"),
                    resolveOrNull(slots, r, "time_slot_id", "time slot"),
                    resolveOrNull(referrals, r, "referral_id", "referral"),
                    date(r, "appointment_date"), time(r, "start_time"), time(r, "end_time"),
                    r.getString("preferred_time_frame"));
            a.restoreDetails(timestamp(r, "arrival_time"), r.getString("additional_notes"));
            a.assignDbId(r.getLong("id"));
            result.put(a.getDbId(), a);
        });
        return result;
    }

    // Is-allocated: adds the resources to their appointments (no capacity check: stored rows are valid)
    public void loadAllocations(Map<Long, Appointment> appointments, Map<Long, Resource> resources) {
        query("load the allocated resources", "SELECT appointment_id, resource_id FROM appointment_resources "
                + "ORDER BY appointment_id, rowid", r -> {
            Appointment a = resolve(appointments, r.getLong(1), "appointment");
            Resource res = resolve(resources, r.getLong(2), "resource");
            a.addResource(res);
            res.allocate(a);
        });
    }

    // second loading pass (consultations refer to appointments and follow-ups refer to consultations)
    public void loadFollowUpLinks(Map<Long, Appointment> appointments, Map<Long, Consultation> consultations) {
        query("load the follow-up requests", "SELECT id, follow_up_of_consultation_id FROM appointments "
                + "WHERE follow_up_of_consultation_id IS NOT NULL ORDER BY id", r -> {
            Appointment a = resolve(appointments, r.getLong(1), "appointment");
            a.restoreFollowUpOf(resolve(consultations, r.getLong(2), "consultation"));
        });
    }

    // Register Patient Arrival: false if the stored appointment is no longer CONFIRMED
    public boolean markArrived(Appointment a, LocalDateTime arrivalTime) {
        return execute("register the arrival", "UPDATE appointments SET status = 'ARRIVED', arrival_time = ? "
                + "WHERE id = ? AND status = 'CONFIRMED'", arrivalTime, id(a, "appointment")) == 1;
    }

    // CO13: false if the stored appointment is no longer ARRIVED. Notes are written only when given,
    // so earlier notes are never replaced by NULL.
    public boolean markCompleted(Appointment a, String additionalNotes) {
        return execute("complete the appointment", "UPDATE appointments SET status = 'COMPLETED', "
                + "additional_notes = COALESCE(?, additional_notes) WHERE id = ? AND status = 'ARRIVED'",
                additionalNotes, id(a, "appointment")) == 1;
    }

    // ---------------------------------------------------- Confirm Pending Appointment

    // true if the stored request is still pending (Requested, no number), i.e. not confirmed or rejected
    // by another program
    public boolean isStillPending(Appointment a) {
        return exists("check the appointment request", "SELECT 1 FROM appointments WHERE id = ? "
                + "AND status = 'REQUESTED' AND appointment_number IS NULL", id(a, "appointment request"));
    }

    // confirmation: the professional, slot, times, number and referral of the selection, and Requested ->
    // Confirmed, only if the row is still pending; then the resources it needs. The follow-up link,
    // the booked-by account and the preferred time frame are not touched. UNIQUE(time_slot_id) and the
    // slot triggers are the final guards. Returns false if the request is no longer pending.
    public boolean confirmPending(Appointment a) {
        String what = "confirm the appointment request";
        long id = id(a, "appointment request");
        if (execute(what, "UPDATE appointments SET appointment_number = ?, status = 'CONFIRMED', professional_id = ?, "
                        + "time_slot_id = ?, referral_id = ?, appointment_date = ?, start_time = ?, end_time = ? "
                        + "WHERE id = ? AND status = 'REQUESTED' AND appointment_number IS NULL",
                a.getAppointmentNumber(), id(a.getProfessional(), "professional"), id(a.getTimeSlot(), "time slot"),
                idOrNull(a.getReferral(), "referral"), a.getDate(), a.getStartTime(), a.getEndTime(), id) != 1) {
            return false;
        }
        for (Resource r : a.getResources()) {
            execute("allocate " + r.getName() + " to " + a.getAppointmentNumber(),
                    "INSERT INTO appointment_resources(appointment_id, resource_id) VALUES (?, ?)", id, id(r, r.getName()));
        }
        return true;
    }

    // rejection: Requested -> Cancelled, only if the row is still pending. A cancelled appointment holds no
    // slot and no resources (CO29 rule of the schema); the follow-up link stays. Returns false if the
    // request is no longer pending.
    public boolean rejectPending(Appointment a) {
        long id = id(a, "appointment request");
        if (execute("reject the appointment request", "UPDATE appointments SET status = 'CANCELLED', time_slot_id = NULL "
                + "WHERE id = ? AND status = 'REQUESTED' AND appointment_number IS NULL", id) != 1) {
            return false;
        }
        execute("free the resources of the rejected request", "DELETE FROM appointment_resources WHERE appointment_id = ?", id);
        return true;
    }

    // the highest stored A<n> number (0 if none); read inside the confirmation transaction
    public int highestNumber() {
        return (int) queryLong("read the appointment numbers", "SELECT COALESCE(MAX(CAST(SUBSTR(appointment_number, 2) "
                + "AS INTEGER)), 0) FROM appointments WHERE appointment_number GLOB 'A[0-9]*'");
    }

    // ---------------------------------------------------- CO29 cancel, Reschedule Appointment

    // CO29: expected status -> Cancelled, the slot freed (the schema's CHECK: a cancelled appointment
    // holds no slot). Number, patient, service, professional, date, times, referral and the
    // appointment_resources rows are kept as history (CO29 note). Returns false if the stored row no
    // longer has the expected status and slot (changed by another program).
    public boolean cancel(Appointment a, AppointmentStatus expected, TimeSlot expectedSlot) {
        return execute("cancel appointment " + a.getAppointmentNumber(), "UPDATE appointments SET status = 'CANCELLED', "
                + "time_slot_id = NULL WHERE id = ? AND status = ? AND time_slot_id IS ?",
                id(a, "appointment"), expected, idOrNull(expectedSlot, "time slot")) == 1;
    }

    // true if a consultation is stored for the appointment (it is then not cancelled)
    public boolean hasConsultation(Appointment a) {
        return exists("check the consultation", "SELECT 1 FROM consultations WHERE appointment_id = ?", id(a, "appointment"));
    }

    // Reschedule: the same row moves from oldSlot to the appointment's new slot, professional, date and
    // times, only if it is still Confirmed on oldSlot; its allocations are replaced by the new ones.
    public boolean reschedule(Appointment a, TimeSlot oldSlot) {
        long id = id(a, "appointment");
        if (execute("reschedule appointment " + a.getAppointmentNumber(), "UPDATE appointments SET professional_id = ?, "
                        + "time_slot_id = ?, appointment_date = ?, start_time = ?, end_time = ? "
                        + "WHERE id = ? AND status = 'CONFIRMED' AND time_slot_id = ?",
                id(a.getProfessional(), "professional"), id(a.getTimeSlot(), "time slot"), a.getDate(), a.getStartTime(),
                a.getEndTime(), id, id(oldSlot, oldSlot.getId())) != 1) {
            return false;
        }
        execute("replace the allocations of " + a.getAppointmentNumber(),
                "DELETE FROM appointment_resources WHERE appointment_id = ?", id);
        for (Resource r : a.getResources()) {
            execute("allocate " + r.getName() + " to " + a.getAppointmentNumber(),
                    "INSERT INTO appointment_resources(appointment_id, resource_id) VALUES (?, ?)", id, id(r, r.getName()));
        }
        return true;
    }

    // ---------------------------------------------------- CO5 re-checks against the database

    // true if a stored appointment already occupies the slot
    public boolean isSlotOccupied(TimeSlot ts) {
        return exists("check time slot " + ts.getId(), "SELECT 1 FROM appointments WHERE time_slot_id = ?",
                id(ts, ts.getId()));
    }

    // Q1: units of r used by active stored appointments that overlap the slot (half-open intervals);
    // the quantity of each appointment is its service's quantityNeeded (D-09)
    public int quantityInUse(Resource r, TimeSlot ts) {
        long rid = id(r, r.getName());
        return (int) queryLong("check the use of " + r.getName(),
                "SELECT COALESCE(SUM(rr.quantity_needed), 0) FROM appointments b "
                        + "JOIN appointment_resources br ON br.appointment_id = b.id AND br.resource_id = ? "
                        + "JOIN resource_requirements rr ON rr.service_type_id = b.service_type_id AND rr.resource_id = ? "
                        + "WHERE b.status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED') AND b.appointment_date = ? "
                        + "AND b.start_time < ? AND ? < b.end_time",
                rid, rid, ts.getDate(), ts.getEndTime(), ts.getStartTime());
    }

    // the same, without the appointment `except` (it is moving, so its own use does not count; CO21 rule 4)
    public int quantityInUse(Resource r, TimeSlot ts, Appointment except) {
        long rid = id(r, r.getName());
        return (int) queryLong("check the use of " + r.getName(),
                "SELECT COALESCE(SUM(rr.quantity_needed), 0) FROM appointments b "
                        + "JOIN appointment_resources br ON br.appointment_id = b.id AND br.resource_id = ? "
                        + "JOIN resource_requirements rr ON rr.service_type_id = b.service_type_id AND rr.resource_id = ? "
                        + "WHERE b.status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED') AND b.appointment_date = ? "
                        + "AND b.start_time < ? AND ? < b.end_time AND b.id <> ?",
                rid, rid, ts.getDate(), ts.getEndTime(), ts.getStartTime(), id(except, "appointment"));
    }

    // the stored pool size of r
    public int quantity(Resource r) {
        return (int) queryLong("read the quantity of " + r.getName(), "SELECT quantity FROM resources WHERE id = ?",
                id(r, r.getName()));
    }
}
