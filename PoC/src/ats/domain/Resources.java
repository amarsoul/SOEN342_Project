package ats.domain;

import java.util.ArrayList;
import java.util.List;

// this is the registry of the resources (rooms, equipment, roles): loaded from the database, and added
// by the Clinic Administrator (CO35). Names are unique, ignoring case.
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
        if (name == null) {
            return null;
        }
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
