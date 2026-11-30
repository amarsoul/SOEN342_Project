package ats.persistence;

import ats.domain.MedicalSpecialty;
import java.util.LinkedHashMap;
import java.util.Map;

// medical_specialties <-> MedicalSpecialty
public class SpecialtyMapper extends Mapper {

    public SpecialtyMapper(Database db) {
        super(db);
    }

    public void insert(MedicalSpecialty ms) {
        ms.assignDbId(insert("specialty " + ms.getName(),
                "INSERT INTO medical_specialties(code, name) VALUES (?, ?)", ms.getCode(), ms.getName()));
    }

    public Map<Long, MedicalSpecialty> loadAll() {
        Map<Long, MedicalSpecialty> result = new LinkedHashMap<>();
        query("load the specialties", "SELECT id, code, name FROM medical_specialties ORDER BY id", r -> {
            MedicalSpecialty ms = new MedicalSpecialty(r.getString("code"), r.getString("name"));
            ms.assignDbId(r.getLong("id"));
            result.put(ms.getDbId(), ms);
        });
        return result;
    }
}
