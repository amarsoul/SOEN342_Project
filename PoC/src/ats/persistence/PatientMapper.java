package ats.persistence;

import ats.domain.Patient;
import ats.domain.SystemDate;
import java.util.LinkedHashMap;
import java.util.Map;

// patients <-> Patient. Dependent Mapping: the patient's clinical record (Has, 1..1) is created
// with it. ClinicalRecord has no Java class before Phase 3a, so it is written but not loaded;
// its rows (and patients.address, not in Java yet) are never changed or deleted.
public class PatientMapper extends Mapper {

    public PatientMapper(Database db) {
        super(db);
    }

    public void insert(Patient p) {
        String what = "patient " + p.getPatientId();
        long id = insert(what,
                "INSERT INTO patients(patient_code, first_name, last_name, phone, date_of_birth, insurance_number) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                p.getPatientId(), p.getFirstName(), p.getLastName(), p.getPhone(), p.getDateOfBirth(),
                p.getInsuranceNumber());
        p.assignDbId(id);
        // record number follows the patient number: PT3 -> CR3
        insert("clinical record of " + p.getPatientId(),
                "INSERT INTO clinical_records(record_number, patient_id, date_opened) VALUES (?, ?, ?)",
                "CR" + p.getPatientId().substring(2), id, SystemDate.today());
    }

    public Map<Long, Patient> loadAll() {
        Map<Long, Patient> result = new LinkedHashMap<>();
        query("load the patients", "SELECT id, patient_code, first_name, last_name, phone, date_of_birth, "
                + "insurance_number FROM patients ORDER BY id", r -> {
            Patient p = new Patient(r.getString("patient_code"), r.getString("first_name"), r.getString("last_name"),
                    r.getString("phone"), date(r, "date_of_birth"), r.getString("insurance_number"));
            p.assignDbId(r.getLong("id"));
            result.put(p.getDbId(), p);
        });
        return result;
    }

    public long count() {
        return queryLong("count the patients", "SELECT COUNT(*) FROM patients");
    }
}
