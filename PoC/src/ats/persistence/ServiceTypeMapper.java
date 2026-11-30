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

    // Requires (association class with quantity_needed), for a new service type. CO36 uses
    // defineRequirement, which also changes an existing requirement.
    public void addRequirement(ServiceType st, ResourceRequirement rr) {
        execute("save requirement of " + st.getId() + " for " + rr.getResource().getName(),
                "INSERT INTO resource_requirements(service_type_id, resource_id, quantity_needed) VALUES (?, ?, ?)",
                id(st, st.getId()), id(rr.getResource(), rr.getResource().getName()), rr.getQuantityNeeded());
    }

    // ------------------------------------------------------------- CO36 and the booking re-checks

    // the stored requirements of st: resource id -> quantity needed
    public Map<Long, Integer> requirementsOf(ServiceType st) {
        Map<Long, Integer> result = new LinkedHashMap<>();
        query("read the requirements of " + st.getId(), "SELECT resource_id, quantity_needed FROM resource_requirements "
                + "WHERE service_type_id = ?", r -> result.put(r.getLong(1), r.getInt(2)), id(st, st.getId()));
        return result;
    }

    // CO36: inserts the requirement, or changes the quantity of the existing one
    public void defineRequirement(ServiceType st, Resource r, int quantityNeeded) {
        String what = "save the requirement of " + st.getId() + " for " + r.getName();
        long sid = id(st, st.getId());
        long rid = id(r, r.getName());
        if (execute(what, "UPDATE resource_requirements SET quantity_needed = ? WHERE service_type_id = ? AND resource_id = ?",
                quantityNeeded, sid, rid) == 0) {
            execute(what, "INSERT INTO resource_requirements(service_type_id, resource_id, quantity_needed) VALUES (?, ?, ?)",
                    sid, rid, quantityNeeded);
        }
    }

    // D-09: true if st needing quantityNeeded of r would overload r for an existing booking. For every
    // active appointment a allocated r, the quantities of all active appointments allocated r that
    // overlap a (half-open, a included) are added, with st's appointments counted at quantityNeeded and
    // the others at their own service's requirement; the sum must not exceed r's stored quantity. Only
    // REQUESTED, CONFIRMED and ARRIVED appointments count (CO21 rule 4); touching appointments do not overlap.
    public boolean wouldOverload(ServiceType st, Resource r, int quantityNeeded) {
        long sid = id(st, st.getId());
        long rid = id(r, r.getName());
        return exists("check the bookings that use " + r.getName(),
                "SELECT 1 FROM appointments a JOIN appointment_resources ar ON ar.appointment_id = a.id AND ar.resource_id = ? "
                        + "WHERE a.status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED') AND a.appointment_date IS NOT NULL "
                        + "AND (SELECT COALESCE(SUM(CASE WHEN b.service_type_id = ? THEN ? ELSE COALESCE(rr.quantity_needed, 0) END), 0) "
                        + "     FROM appointments b "
                        + "     JOIN appointment_resources br ON br.appointment_id = b.id AND br.resource_id = ? "
                        + "     LEFT JOIN resource_requirements rr ON rr.service_type_id = b.service_type_id AND rr.resource_id = ? "
                        + "     WHERE b.status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED') "
                        + "       AND b.appointment_date = a.appointment_date "
                        + "       AND b.start_time < a.end_time AND a.start_time < b.end_time) "
                        + "    > (SELECT quantity FROM resources WHERE id = ?)",
                rid, sid, quantityNeeded, rid, rid, rid);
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
