package ats.domain;

import java.util.ArrayList;
import java.util.List;

// this is the registry of the resources (rooms, equipment, roles). There is no resource menu yet
// (Phase 3c): resources are only loaded from the database so bookings respect their capacity.
public class Resources {

    private final List<Resource> resources = new ArrayList<>();

    public void register(Resource r) {
        if (find(r.getName()) != null) {
            throw new DomainException("resource already exists: " + r.getName());
        }
        resources.add(r);
    }

    // the resource with this name, or null
    public Resource find(String name) {
        for (Resource r : resources) {
            if (r.getName().equalsIgnoreCase(name.trim())) {
                return r;
            }
        }
        return null;
    }

    public List<Resource> getAll() {
        return resources;
    }
}
