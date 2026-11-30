package ats.persistence;

import ats.domain.Availability;
import ats.domain.ClinicLocation;
import ats.domain.HealthcareProfessional;
import ats.domain.Repetition;
import java.time.DayOfWeek;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

// availabilities (+ availability_days) <-> Availability. The Java flag "specified" is workflow state
// and is not stored: a stored availability is always confirmed.
public class AvailabilityMapper extends Mapper {

    public AvailabilityMapper(Database db) {
        super(db);
    }

    public void insert(Availability av) {
        String what = "availability of " + av.getProfessional().getId();
        long id = insert(what,
                "INSERT INTO availabilities(professional_id, location_id, from_date, to_date, repetition, day_of_month, "
                        + "start_time, end_time, slot_duration_minutes) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id(av.getProfessional(), av.getProfessional().getId()), id(av.getLocation(), av.getLocation().getName()),
                av.getFromDate(), av.getToDate(), av.getRepetition(), av.getDayOfMonth(), av.getStartTime(),
                av.getEndTime(), av.getSlotDurationMinutes());
        av.assignDbId(id);
        for (DayOfWeek d : av.getDaysOfWeek()) {
            execute("save the days of the " + what,
                    "INSERT INTO availability_days(availability_id, day_of_week) VALUES (?, ?)", id, d.getValue());
        }
    }

    public Map<Long, Availability> loadAll(Map<Long, HealthcareProfessional> professionals,
                                           Map<Long, ClinicLocation> locations) {
        Map<Long, Set<DayOfWeek>> days = new HashMap<>();
        query("load the availability days", "SELECT availability_id, day_of_week FROM availability_days", r ->
                days.computeIfAbsent(r.getLong(1), k -> EnumSet.noneOf(DayOfWeek.class)).add(DayOfWeek.of(r.getInt(2))));

        Map<Long, Availability> result = new LinkedHashMap<>();
        query("load the availabilities", "SELECT id, professional_id, location_id, from_date, to_date, repetition, "
                + "day_of_month, start_time, end_time, slot_duration_minutes FROM availabilities ORDER BY id", r -> {
            long id = r.getLong("id");
            Availability av = Availability.restore(resolve(professionals, r.getLong("professional_id"), "professional"),
                    resolve(locations, r.getLong("location_id"), "location"), date(r, "from_date"), date(r, "to_date"),
                    enumValue(Repetition.class, r.getString("repetition"), "repetition"), days.get(id),
                    intOrNull(r, "day_of_month"), time(r, "start_time"), time(r, "end_time"),
                    r.getInt("slot_duration_minutes"));
            av.assignDbId(id);
            result.put(id, av);
        });
        return result;
    }
}
