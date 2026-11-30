package ats.persistence;

import ats.domain.ClinicLocation;
import java.util.LinkedHashMap;
import java.util.Map;

// clinic_locations <-> ClinicLocation
public class LocationMapper extends Mapper {

    public LocationMapper(Database db) {
        super(db);
    }

    public void insert(ClinicLocation cl) {
        cl.assignDbId(insert("location " + cl.getName(),
                "INSERT INTO clinic_locations(name, address, phone) VALUES (?, ?, ?)",
                cl.getName(), cl.getAddress(), cl.getPhone()));
    }

    // id -> location, in insertion order
    public Map<Long, ClinicLocation> loadAll() {
        Map<Long, ClinicLocation> result = new LinkedHashMap<>();
        query("load the clinic locations", "SELECT id, name, address, phone FROM clinic_locations ORDER BY id", r -> {
            ClinicLocation cl = new ClinicLocation(r.getString("name"), r.getString("address"), r.getString("phone"));
            cl.assignDbId(r.getLong("id"));
            result.put(cl.getDbId(), cl);
        });
        return result;
    }
}
