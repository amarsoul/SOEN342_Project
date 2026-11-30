package ats.persistence;

import ats.domain.Appointment;
import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import ats.domain.Patient;
import ats.domain.Priority;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import ats.domain.UserAccount;
import ats.domain.WaitingListEntry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// waiting_list_entries <-> WaitingListEntry (CO20, CO28-CO34, and CO5 for an accepted offer).
// Every status change is a conditional UPDATE from the status this program expects (and, for an offer,
// the slot it expects), so a change made meanwhile by another program is never overwritten: the
// method returns false and the caller refuses the operation. The schema's CHECKs keep OFFERED <=>
// offered_slot_id and SCHEDULED <=> resulting_appointment_id, and UNIQUE(offered_slot_id) means a slot
// is never offered twice. Rows are never deleted.
public class WaitingListMapper extends Mapper {

    private static final String RANK = "CASE w.priority WHEN 'URGENT' THEN 1 WHEN 'HIGH' THEN 2 ELSE 3 END";

    public WaitingListMapper(Database db) {
        super(db);
    }

    public void insert(WaitingListEntry w) {
        w.assignDbId(insert("waiting list entry of " + w.getPatient().getPatientId(),
                "INSERT INTO waiting_list_entries(patient_id, added_by_user_id, requested_professional_id, "
                        + "requested_specialty_id, requested_service_type_id, from_date, to_date, reason, priority, status, "
                        + "date_requested, offered_slot_id, resulting_appointment_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id(w.getPatient(), "patient"), id(w.getAddedBy(), "user account"),
                idOrNull(w.getRequestedProfessional(), "professional"), idOrNull(w.getRequestedSpecialty(), "specialty"),
                idOrNull(w.getRequestedServiceType(), "service type"), w.getFromDate(), w.getToDate(), w.getReason(),
                w.getPriority(), w.getStatus(), w.getDateRequested(), idOrNull(w.getOfferedSlot(), "time slot"),
                idOrNull(w.getAppointment(), "appointment")));
    }

    // every entry, whatever its status (an Offered entry reserves its slot again)
    public Map<Long, WaitingListEntry> loadAll(Map<Long, Patient> patients, Map<Long, UserAccount> users,
                                               Map<Long, HealthcareProfessional> professionals,
                                               Map<Long, MedicalSpecialty> specialties,
                                               Map<Long, ServiceType> serviceTypes, Map<Long, TimeSlot> slots,
                                               Map<Long, Appointment> appointments) {
        Map<Long, WaitingListEntry> result = new LinkedHashMap<>();
        query("load the waiting list", "SELECT id, patient_id, added_by_user_id, requested_professional_id, "
                + "requested_specialty_id, requested_service_type_id, from_date, to_date, reason, priority, status, "
                + "date_requested, offered_slot_id, resulting_appointment_id FROM waiting_list_entries ORDER BY id", r -> {
            WaitingListEntry w = WaitingListEntry.restore(
                    resolve(patients, r.getLong("patient_id"), "patient"),
                    resolve(users, r.getLong("added_by_user_id"), "user account"),
                    resolveOrNull(professionals, r, "requested_professional_id", "professional"),
                    resolveOrNull(specialties, r, "requested_specialty_id", "specialty"),
                    resolveOrNull(serviceTypes, r, "requested_service_type_id", "service type"),
                    date(r, "from_date"), date(r, "to_date"), r.getString("reason"),
                    enumValue(Priority.class, r.getString("priority"), "priority"),
                    timestamp(r, "date_requested"),
                    enumValue(WaitingListEntry.Status.class, r.getString("status"), "waiting list status"),
                    resolveOrNull(slots, r, "offered_slot_id", "time slot"),
                    resolveOrNull(appointments, r, "resulting_appointment_id", "appointment"));
            w.assignDbId(r.getLong("id"));
            result.put(w.getDbId(), w);
        });
        return result;
    }

    // ------------------------------------------------------------------ reads inside a transaction

    // the stored status of w, or null if the row does not exist
    public WaitingListEntry.Status status(WaitingListEntry w) {
        String[] s = {null};
        query("read the waiting list entry", "SELECT status FROM waiting_list_entries WHERE id = ?",
                r -> s[0] = r.getString(1), id(w, "waiting list entry"));
        return s[0] == null ? null : enumValue(WaitingListEntry.Status.class, s[0], "waiting list status");
    }

    // the stored Offered entry that holds ts, as {entry id, patient id}, or null
    public long[] offerOf(TimeSlot ts) {
        long[][] found = {null};
        query("read the offer of " + ts.getId(), "SELECT id, patient_id FROM waiting_list_entries "
                + "WHERE offered_slot_id = ? AND status = 'OFFERED'", r -> found[0] = new long[]{r.getLong(1), r.getLong(2)},
                id(ts, ts.getId()));
        return found[0];
    }

    // true if the slot is offered (in the database) to another patient's entry
    public boolean isOfferedToAnotherPatient(TimeSlot ts, Patient p) {
        return exists("check the offers of " + ts.getId(),
                "SELECT 1 FROM waiting_list_entries WHERE offered_slot_id = ? AND status = 'OFFERED' AND patient_id <> ?",
                id(ts, ts.getId()), id(p, p.getPatientId()));
    }

    // CO29 on the stored rows: the ids of the WAITING entries eligible for ts, ranked (priority, oldest
    // request, id). freedService as in WaitingListEntry.isEligibleFor.
    public List<Long> eligibleIds(TimeSlot ts, ServiceType freedService) {
        String serviceRule = freedService != null
                ? "w.requested_service_type_id = ?"
                : "(EXISTS (SELECT 1 FROM service_providers sp WHERE sp.service_type_id = w.requested_service_type_id "
                        + "AND sp.professional_id = ?) AND (SELECT duration_minutes FROM service_types s "
                        + "WHERE s.id = w.requested_service_type_id) <= ?)";
        List<Object> params = new ArrayList<>();
        long hp = id(ts.getProfessional(), ts.getProfessional().getId());
        params.add(hp);
        params.add(hp);
        if (freedService != null) {
            params.add(id(freedService, freedService.getId()));
        } else {
            params.add(hp);
            params.add(ts.getDurationMinutes());
        }
        params.add(ts.getDate());
        params.add(ts.getDate());
        List<Long> ids = new ArrayList<>();
        query("find the eligible waiting list entries", "SELECT w.id FROM waiting_list_entries w "
                + "WHERE w.status = 'WAITING' "
                + "AND (w.requested_professional_id IS NULL OR w.requested_professional_id = ?) "
                + "AND (w.requested_specialty_id IS NULL OR EXISTS (SELECT 1 FROM professional_specialties ps "
                + "WHERE ps.professional_id = ? AND ps.specialty_id = w.requested_specialty_id)) "
                + "AND (w.requested_service_type_id IS NULL OR " + serviceRule + ") "
                + "AND (w.from_date IS NULL OR (w.from_date <= ? AND ? <= w.to_date)) "
                + "ORDER BY " + RANK + ", w.date_requested, w.id", r -> ids.add(r.getLong(1)), params.toArray());
        return ids;
    }

    // ------------------------------------------------------------------ conditional transitions

    // CO30: Waiting -> Offered with ts, only if the row is still Waiting without an offer and no other
    // entry holds ts
    public boolean markOffered(WaitingListEntry w, TimeSlot ts) {
        if (offerOf(ts) != null) {
            return false;
        }
        return execute("offer " + ts.getId(), "UPDATE waiting_list_entries SET status = 'OFFERED', offered_slot_id = ? "
                + "WHERE id = ? AND status = 'WAITING' AND offered_slot_id IS NULL",
                id(ts, ts.getId()), id(w, "waiting list entry")) == 1;
    }

    // CO5 step 6: the patient accepted the offer of ts; must run after the appointment is saved
    public boolean markScheduled(WaitingListEntry w, TimeSlot ts, Appointment a) {
        return execute("schedule the waiting list entry",
                "UPDATE waiting_list_entries SET status = 'SCHEDULED', offered_slot_id = NULL, resulting_appointment_id = ? "
                        + "WHERE id = ? AND status = 'OFFERED' AND offered_slot_id = ?",
                id(a, "appointment"), id(w, "waiting list entry"), id(ts, ts.getId())) == 1;
    }

    // CO31: Offered (with ts) -> OfferDeclined
    public boolean markDeclined(WaitingListEntry w, TimeSlot ts) {
        return execute("record the declined offer", "UPDATE waiting_list_entries SET status = 'OFFER_DECLINED', "
                + "offered_slot_id = NULL WHERE id = ? AND status = 'OFFERED' AND offered_slot_id = ?",
                id(w, "waiting list entry"), id(ts, ts.getId())) == 1;
    }

    // CO32: Offered (with ts) -> Waiting
    public boolean markNotAnswered(WaitingListEntry w, TimeSlot ts) {
        return execute("record the unanswered offer", "UPDATE waiting_list_entries SET status = 'WAITING', "
                + "offered_slot_id = NULL WHERE id = ? AND status = 'OFFERED' AND offered_slot_id = ?",
                id(w, "waiting list entry"), id(ts, ts.getId())) == 1;
    }

    // CO33: expected status (and offered slot, if any) -> Removed
    public boolean markRemoved(WaitingListEntry w, WaitingListEntry.Status expected, TimeSlot offered) {
        if (offered != null) {
            return execute("remove the waiting list entry", "UPDATE waiting_list_entries SET status = 'REMOVED', "
                    + "offered_slot_id = NULL WHERE id = ? AND status = ? AND offered_slot_id = ?",
                    id(w, "waiting list entry"), expected, id(offered, offered.getId())) == 1;
        }
        return execute("remove the waiting list entry", "UPDATE waiting_list_entries SET status = 'REMOVED' "
                + "WHERE id = ? AND status = ? AND offered_slot_id IS NULL", id(w, "waiting list entry"), expected) == 1;
    }

    // CO34: only a Waiting entry
    public boolean updatePriority(WaitingListEntry w, Priority priority) {
        return execute("change the priority", "UPDATE waiting_list_entries SET priority = ? "
                + "WHERE id = ? AND status = 'WAITING'", priority, id(w, "waiting list entry")) == 1;
    }
}
