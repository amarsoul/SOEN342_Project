package ats.persistence;

import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import ats.domain.Resource;
import ats.domain.ResourceRequirement;
import ats.domain.ServiceType;
import java.util.LinkedHashMap;
import java.util.Map;

// service_types (+ service_providers, resource_requirements) <-> ServiceType, ResourceRequirement
public class ServiceTypeMapper extends Mapper {

    public ServiceTypeMapper(Database db) {
        super(db);
    }

    // the service type with its current providers and resource requirements
    public void insert(ServiceType st) {
        st.assignDbId(insert("service type " + st.getId(),
                "INSERT INTO service_types(service_code, name, duration_minutes, requires_referral, specialty_id) "
                        + "VALUES (?, ?, ?, ?, ?)",
                st.getId(), st.getName(), st.getDurationMinutes(), st.isRequiresReferral(),
                idOrNull(st.getSpecialty(), "specialty")));
        for (HealthcareProfessional hp : st.getProviders()) {
            addProvider(st, hp);
        }
        for (ResourceRequirement rr : st.getRequirements()) {
            addRequirement(st, rr);
        }
    }

    // Provides (a link that already exists is left as it is)
    public void addProvider(ServiceType st, HealthcareProfessional hp) {
        execute("link " + hp.getId() + " to service " + st.getId(),
                "INSERT OR IGNORE INTO service_providers(service_type_id, professional_id) VALUES (?, ?)",
                id(st, st.getId()), id(hp, hp.getId()));
    }

    // Requires (association class with quantity_needed). Changing an existing requirement is
    // defineResourceRequirement (CO36, Phase 3c): before raising it, that operation must re-check
    // the active bookings that already use the resource (D-09).
    public void addRequirement(ServiceType st, ResourceRequirement rr) {
        execute("save requirement of " + st.getId() + " for " + rr.getResource().getName(),
                "INSERT INTO resource_requirements(service_type_id, resource_id, quantity_needed) VALUES (?, ?, ?)",
                id(st, st.getId()), id(rr.getResource(), rr.getResource().getName()), rr.getQuantityNeeded());
    }

    public Map<Long, ServiceType> loadAll(Map<Long, MedicalSpecialty> specialties,
                                          Map<Long, HealthcareProfessional> professionals,
                                          Map<Long, Resource> resources) {
        Map<Long, ServiceType> result = new LinkedHashMap<>();
        query("load the service types", "SELECT id, service_code, name, duration_minutes, requires_referral, specialty_id "
                + "FROM service_types ORDER BY id", r -> {
            ServiceType st = new ServiceType(r.getString("service_code"), r.getString("name"), r.getInt("duration_minutes"),
                    r.getInt("requires_referral") == 1, resolveOrNull(specialties, r, "specialty_id", "specialty"));
            st.assignDbId(r.getLong("id"));
            result.put(st.getDbId(), st);
        });
        query("load the service providers", "SELECT service_type_id, professional_id FROM service_providers "
                + "ORDER BY service_type_id, rowid", r ->
                resolve(result, r.getLong(1), "service type").addProvider(resolve(professionals, r.getLong(2), "professional")));
        query("load the resource requirements", "SELECT service_type_id, resource_id, quantity_needed "
                + "FROM resource_requirements ORDER BY service_type_id, rowid", r ->
                resolve(result, r.getLong(1), "service type")
                        .addRequirement(resolve(resources, r.getLong(2), "resource"), r.getInt(3)));
        return result;
    }
}
