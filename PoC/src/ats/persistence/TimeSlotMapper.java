package ats.persistence;

import ats.domain.Availability;
import ats.domain.ClinicLocation;
import ats.domain.HealthcareProfessional;
import ats.domain.TimeSlot;
import java.util.LinkedHashMap;
import java.util.Map;

// time_slots <-> TimeSlot. isAvailable and the occupant are not stored: they are derived from the
// appointment that occupies the slot (the loader sets them).
public class TimeSlotMapper extends Mapper {

    public TimeSlotMapper(Database db) {
        super(db);
    }

    public void insert(TimeSlot ts) {
        ts.assignDbId(insert("time slot " + ts.getId(),
                "INSERT INTO time_slots(slot_code, professional_id, location_id, availability_id, slot_date, start_time, "
                        + "end_time) VALUES (?, ?, ?, ?, ?, ?, ?)",
                ts.getId(), id(ts.getProfessional(), ts.getProfessional().getId()),
                id(ts.getLocation(), ts.getLocation().getName()), idOrNull(ts.getAvailability(), "availability"),
                ts.getDate(), ts.getStartTime(), ts.getEndTime()));
    }

    public Map<Long, TimeSlot> loadAll(Map<Long, HealthcareProfessional> professionals,
                                       Map<Long, ClinicLocation> locations, Map<Long, Availability> availabilities) {
        Map<Long, TimeSlot> result = new LinkedHashMap<>();
        query("load the time slots", "SELECT id, slot_code, professional_id, location_id, availability_id, slot_date, "
                + "start_time, end_time FROM time_slots ORDER BY id", r -> {
            TimeSlot ts = new TimeSlot(r.getString("slot_code"), date(r, "slot_date"), time(r, "start_time"),
                    time(r, "end_time"), resolve(professionals, r.getLong("professional_id"), "professional"),
                    resolve(locations, r.getLong("location_id"), "location"),
                    resolveOrNull(availabilities, r, "availability_id", "availability"));
            ts.assignDbId(r.getLong("id"));
            result.put(ts.getDbId(), ts);
        });
        return result;
    }

    // true if the slot row still exists (another program cannot delete it today, but the check is cheap)
    public boolean exists(TimeSlot ts) {
        return exists("check time slot " + ts.getId(), "SELECT 1 FROM time_slots WHERE id = ?", id(ts, ts.getId()));
    }
}
