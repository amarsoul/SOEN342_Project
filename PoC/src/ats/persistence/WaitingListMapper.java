package ats.persistence;

import ats.domain.Appointment;
import ats.domain.Patient;
import ats.domain.TimeSlot;
import ats.domain.WaitingListEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// waiting_list_entries, only what booking needs in Phase 2. The waiting list itself (adding entries,
// offers, removal, CO28-CO34) is Phase 3c: the Java WaitingListEntry has only a patient, an offered
// slot and a status, so only entries that currently OFFER a slot are loaded, to keep that slot
// reserved for its patient. Other rows are not loaded and never changed.
public class WaitingListMapper extends Mapper {

    public WaitingListMapper(Database db) {
        super(db);
    }

    public List<WaitingListEntry> loadOffers(Map<Long, Patient> patients, Map<Long, TimeSlot> slots) {
        List<WaitingListEntry> result = new ArrayList<>();
        query("load the waiting list offers", "SELECT id, patient_id, offered_slot_id FROM waiting_list_entries "
                + "WHERE status = 'OFFERED' ORDER BY id", r -> {
            WaitingListEntry w = new WaitingListEntry(resolve(patients, r.getLong("patient_id"), "patient"));
            w.assignDbId(r.getLong("id"));
            w.offer(resolve(slots, r.getLong("offered_slot_id"), "time slot"));
            result.add(w);
        });
        return result;
    }

    // true if the slot is offered (in the database) to another patient's entry
    public boolean isOfferedToAnotherPatient(TimeSlot ts, Patient p) {
        return exists("check the offers of " + ts.getId(),
                "SELECT 1 FROM waiting_list_entries WHERE offered_slot_id = ? AND status = 'OFFERED' AND patient_id <> ?",
                id(ts, ts.getId()), id(p, p.getPatientId()));
    }

    // CO5 step 6: the patient accepted the offer; must run after the appointment INSERT
    public void markScheduled(WaitingListEntry w, Appointment a) {
        int changed = execute("schedule the waiting list entry",
                "UPDATE waiting_list_entries SET status = 'SCHEDULED', offered_slot_id = NULL, resulting_appointment_id = ? "
                        + "WHERE id = ? AND status = 'OFFERED'",
                id(a, "appointment"), id(w, "waiting list entry"));
        if (changed != 1) {
            throw new PersistenceException("the waiting list offer for this slot is no longer open");
        }
    }
}
