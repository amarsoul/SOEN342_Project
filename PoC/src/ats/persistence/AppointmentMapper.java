package ats.persistence;

import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.CalendarEvent;
import ats.domain.CalendarExportSelection;
import ats.domain.Consultation;
import ats.domain.HealthcareProfessional;
import ats.domain.Patient;
import ats.domain.Referral;
import ats.domain.Resource;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import ats.domain.UserAccount;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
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

    // confirmation of a request that had NO slot stored (a CO12 follow-up): the professional, slot, times,
    // number and referral chosen by staff, and Requested -> Confirmed, only if the row is still pending and
    // still has no slot; then the resources it needs, only if it has no allocation yet (a slotless request
    // never has one). A request that already reserved a slot is confirmed by confirmReservedRequest, which
    // keeps its allocations. The follow-up link, the booked-by account and the preferred time frame are not
    // touched. UNIQUE(time_slot_id) and the slot triggers are the final guards. Returns false if the request
    // is no longer pending, holds a slot, or has allocations.
    public boolean confirmPending(Appointment a) {
        String what = "confirm the appointment request";
        long id = id(a, "appointment request");
        if (exists(what, "SELECT 1 FROM appointment_resources WHERE appointment_id = ?", id)) {
            return false;
        }
        if (execute(what, "UPDATE appointments SET appointment_number = ?, status = 'CONFIRMED', professional_id = ?, "
                        + "time_slot_id = ?, referral_id = ?, appointment_date = ?, start_time = ?, end_time = ? "
                        + "WHERE id = ? AND status = 'REQUESTED' AND appointment_number IS NULL AND time_slot_id IS NULL",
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

    // rejection: Requested -> Cancelled, only if the row is still pending and still holds expectedSlot (the
    // slot it reserved, or null for a request without a stored slot). A cancelled appointment holds no slot
    // and no resources (CO29 rule of the schema), so the reservation and its allocations are freed; the
    // professional, date, times, referral and follow-up link stay as history. Returns false if the request
    // is no longer pending or no longer holds expectedSlot.
    public boolean rejectPending(Appointment a, TimeSlot expectedSlot) {
        long id = id(a, "appointment request");
        if (execute("reject the appointment request", "UPDATE appointments SET status = 'CANCELLED', time_slot_id = NULL "
                + "WHERE id = ? AND status = 'REQUESTED' AND appointment_number IS NULL AND time_slot_id IS ?", id,
                idOrNull(expectedSlot, "time slot")) != 1) {
            return false;
        }
        execute("free the resources of the rejected request", "DELETE FROM appointment_resources WHERE appointment_id = ?", id);
        return true;
    }

    // ---------------------------------------------------- Request Appointment (Task 11)

    // ownership check before a reserved request is confirmed: the stored row is still this pending request,
    // with the slot, professional, patient, service, date, times and referral this program knows, and no
    // other appointment occupies the slot
    public boolean isReservedRequestUnchanged(Appointment a) {
        long id = id(a, "appointment request");
        TimeSlot ts = a.getTimeSlot();
        boolean same = exists("check the appointment request", "SELECT 1 FROM appointments WHERE id = ? "
                        + "AND status = 'REQUESTED' AND appointment_number IS NULL AND time_slot_id = ? "
                        + "AND professional_id = ? AND patient_id = ? AND service_type_id = ? AND appointment_date = ? "
                        + "AND start_time = ? AND end_time = ? AND referral_id IS ?",
                id, id(ts, ts.getId()), id(a.getProfessional(), "professional"), id(a.getPatient(), "patient"),
                id(a.getServiceType(), "service type"), a.getDate(), a.getStartTime(), a.getEndTime(),
                idOrNull(a.getReferral(), "referral"));
        return same && !exists("check time slot " + ts.getId(), "SELECT 1 FROM appointments WHERE time_slot_id = ? "
                + "AND id <> ?", id(ts, ts.getId()), id);
    }

    // the ids of the resources stored as allocated to a
    public java.util.Set<Long> allocatedResourceIds(Appointment a) {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        query("read the allocations", "SELECT resource_id FROM appointment_resources WHERE appointment_id = ?",
                r -> ids.add(r.getLong(1)), id(a, "appointment"));
        return ids;
    }

    // confirmation of a request that reserved its slot: number and Requested -> Confirmed on the SAME row,
    // only if it is still pending on the same slot and professional. Its appointment_resources rows were
    // stored when it was submitted and are kept as they are: nothing is inserted, so no allocation is
    // duplicated. Returns false if the stored row changed.
    public boolean confirmReservedRequest(Appointment a) {
        TimeSlot ts = a.getTimeSlot();
        return execute("confirm the appointment request", "UPDATE appointments SET appointment_number = ?, "
                        + "status = 'CONFIRMED' WHERE id = ? AND status = 'REQUESTED' AND appointment_number IS NULL "
                        + "AND time_slot_id = ? AND professional_id = ?",
                a.getAppointmentNumber(), id(a, "appointment request"), id(ts, ts.getId()),
                id(a.getProfessional(), "professional")) == 1;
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

    // ---------------------------------------------------- iCal export (read only)

    // the booked appointments of the selection on or after `from`, read from the stored rows (never from
    // the registries, which another program may have made stale), as privacy-safe calendar events.
    // Booked = CONFIRMED, ARRIVED, COMPLETED or NO_SHOW with an appointment number, a professional, a slot
    // and a date with start < end; CANCELLED and REQUESTED rows are left out. Only safe columns are read:
    // no column of patients, referrals (except the issuer's is_external flag), consultations, clinical
    // records, nor arrival_time or additional_notes. Ordered by date, start time, number, id.
    public List<CalendarEvent> findCalendarEvents(CalendarExportSelection selection, LocalDate from) {
        String filter;
        Object value;
        switch (selection.getMode()) {
            case PROFESSIONAL -> {
                filter = "h.is_external = 0 AND (h.professional_code = ? COLLATE NOCASE OR h.licence_number = ? "
                        + "COLLATE NOCASE)";
                value = selection.getId();
            }
            case PATIENT -> {
                filter = "a.patient_id = (SELECT p.id FROM patients p WHERE p.patient_code = ? COLLATE NOCASE)";
                value = selection.getId();
            }
            default -> {
                filter = "EXISTS (SELECT 1 FROM referrals r JOIN healthcare_professionals i "
                        + "ON i.id = r.issued_by_professional_id WHERE r.id = a.referral_id AND i.is_external = ?)";
                value = selection.getReferralType() == ats.domain.ReferralType.EXTERNAL ? 1 : 0;
            }
        }
        List<Object> params = new ArrayList<>();
        params.add(from);
        params.add(value);
        if (selection.getMode() == CalendarExportSelection.Mode.PROFESSIONAL) {
            params.add(value);
        }
        List<CalendarEvent> events = new ArrayList<>();
        query("read the appointments to export", "SELECT a.id, a.appointment_number, a.appointment_date, a.start_time, "
                + "a.end_time, s.name AS service_name, h.profession, h.first_name, h.last_name, l.name AS location_name "
                + "FROM appointments a "
                + "JOIN service_types s ON s.id = a.service_type_id "
                + "JOIN healthcare_professionals h ON h.id = a.professional_id "
                + "JOIN time_slots t ON t.id = a.time_slot_id "
                + "JOIN clinic_locations l ON l.id = t.location_id "
                + "WHERE a.status IN ('CONFIRMED', 'ARRIVED', 'COMPLETED', 'NO_SHOW') "
                + "AND a.appointment_number IS NOT NULL AND a.appointment_date IS NOT NULL "
                + "AND a.start_time IS NOT NULL AND a.end_time IS NOT NULL AND a.start_time < a.end_time "
                + "AND a.appointment_date >= ? AND " + filter + " "
                + "ORDER BY a.appointment_date, a.start_time, a.appointment_number, a.id", r -> events.add(
                        CalendarEvent.bookedAppointment(r.getLong("id"), r.getString("appointment_number"),
                                date(r, "appointment_date"), time(r, "start_time"), time(r, "end_time"),
                                r.getString("service_name"),
                                r.getString("profession") + " " + r.getString("first_name") + " " + r.getString("last_name"),
                                r.getString("location_name"))),
                params.toArray());
        return events;
    }
}
