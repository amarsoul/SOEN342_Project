package ats.persistence;

import ats.domain.ClinicLocation;
import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import java.util.LinkedHashMap;
import java.util.Map;

// healthcare_professionals (+ professional_specialties, professional_locations) <-> HealthcareProfessional.
// One table for the domain subclasses (DOMAIN-DATABASE-MAPPING.md): a clinic professional has
// is_external = 0 and no practice_address; an external physician (Record External Referral, Phase 3b)
// has is_external = 1, its practice_address, and no specialty, location, slot or service rows.
public class ProfessionalMapper extends Mapper {

    public ProfessionalMapper(Database db) {
        super(db);
    }

    // the professional and its current specialties and locations
    public void insert(HealthcareProfessional hp) {
        hp.assignDbId(insert("professional " + hp.getId(),
                "INSERT INTO healthcare_professionals(professional_code, licence_number, first_name, last_name, phone, "
                        + "profession, is_external, practice_address) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                hp.getId(), hp.getLicenceNumber(), hp.getFirstName(), hp.getLastName(), hp.getPhone(),
                hp.getProfession(), hp.isExternal() ? 1 : 0, hp.isExternal() ? hp.getPracticeAddress() : null));
        int position = 0;
        for (MedicalSpecialty ms : hp.getSpecialties()) {
            addSpecialty(hp, ms, position++);
        }
        for (ClinicLocation cl : hp.getLocations()) {
            addLocation(hp, cl);
        }
    }

    // Specializes-in; position keeps the order of the Java set (the first one is the main specialty)
    public void addSpecialty(HealthcareProfessional hp, MedicalSpecialty ms, int position) {
        execute("link " + hp.getId() + " to specialty " + ms.getName(),
                "INSERT OR IGNORE INTO professional_specialties(professional_id, specialty_id, position) VALUES (?, ?, ?)",
                id(hp, hp.getId()), id(ms, ms.getName()), position);
    }

    // Practises-at
    public void addLocation(HealthcareProfessional hp, ClinicLocation cl) {
        execute("link " + hp.getId() + " to location " + cl.getName(),
                "INSERT OR IGNORE INTO professional_locations(professional_id, location_id) VALUES (?, ?)",
                id(hp, hp.getId()), id(cl, cl.getName()));
    }

    public Map<Long, HealthcareProfessional> loadAll(Map<Long, MedicalSpecialty> specialties,
                                                     Map<Long, ClinicLocation> locations) {
        Map<Long, HealthcareProfessional> result = new LinkedHashMap<>();
        query("load the professionals", "SELECT id, professional_code, licence_number, first_name, last_name, phone, "
                + "profession, is_external, practice_address FROM healthcare_professionals ORDER BY id", r -> {
            HealthcareProfessional hp = r.getInt("is_external") == 1
                    ? HealthcareProfessional.restoreExternal(r.getString("professional_code"), r.getString("first_name"),
                            r.getString("last_name"), r.getString("phone"), r.getString("profession"),
                            r.getString("licence_number"), r.getString("practice_address"))
                    : HealthcareProfessional.restore(r.getString("professional_code"),
                            r.getString("first_name"), r.getString("last_name"), r.getString("phone"),
                            r.getString("profession"), r.getString("licence_number"));
            hp.assignDbId(r.getLong("id"));
            result.put(hp.getDbId(), hp);
        });
        query("load the professional specialties", "SELECT professional_id, specialty_id FROM professional_specialties "
                + "ORDER BY professional_id, position, rowid", r ->
                resolve(result, r.getLong(1), "professional").addSpecialty(resolve(specialties, r.getLong(2), "specialty")));
        query("load the professional locations", "SELECT professional_id, location_id FROM professional_locations "
                + "ORDER BY professional_id, rowid", r ->
                resolve(result, r.getLong(1), "professional").addLocation(resolve(locations, r.getLong(2), "location")));
        return result;
    }

    // the stored professional with this professional id or licence number (case ignored): TRUE if it is
    // an external physician, FALSE if a clinic professional, null if there is none
    public Boolean isExternal(String professionalId) {
        Boolean[] external = {null};
        query("find professional " + professionalId, "SELECT is_external FROM healthcare_professionals "
                + "WHERE professional_code = ? COLLATE NOCASE OR licence_number = ? COLLATE NOCASE",
                r -> external[0] = r.getInt(1) == 1, professionalId, professionalId);
        return external[0];
    }
}
