package ats.persistence;

import ats.domain.ClinicLocation;
import ats.domain.Resource;
import ats.domain.ResourceType;
import java.util.LinkedHashMap;
import java.util.Map;

// resources <-> Resource (pool model: quantity = number of identical units usable at the same time)
public class ResourceMapper extends Mapper {

    public ResourceMapper(Database db) {
        super(db);
    }

    public void insert(Resource r) {
        if (r.getType() == null) {
            throw new PersistenceException("cannot save resource " + r.getName() + ": its type (room, equipment, role) is missing");
        }
        r.assignDbId(insert("resource " + r.getName(),
                "INSERT INTO resources(name, type, quantity, location_id) VALUES (?, ?, ?, ?)",
                r.getName(), r.getType(), r.getQuantity(), idOrNull(r.getLocation(), "location")));
    }

    // CO35 re-check: a stored resource already has this name (names are unique, ignoring case)
    public boolean nameExists(String name) {
        return exists("check the resource name", "SELECT 1 FROM resources WHERE name = ? COLLATE NOCASE", name.trim());
    }

    public Map<Long, Resource> loadAll(Map<Long, ClinicLocation> locations) {
        Map<Long, Resource> result = new LinkedHashMap<>();
        query("load the resources", "SELECT id, name, type, quantity, location_id FROM resources ORDER BY id", r -> {
            Resource res = new Resource(r.getString("name"), enumValue(ResourceType.class, r.getString("type"), "resource type"),
                    r.getInt("quantity"), resolveOrNull(locations, r, "location_id", "location"));
            res.assignDbId(r.getLong("id"));
            result.put(res.getDbId(), res);
        });
        return result;
    }
}
