package ats.persistence;

import ats.domain.ClinicalRecord;
import ats.domain.Patient;
import ats.domain.SystemDate;
import java.util.LinkedHashMap;
import java.util.Map;

// patients <-> Patient. Dependent Mapping: the patient's clinical record (Has, 1..1) is opened
// with it (ClinicalRecordMapper). patients.address is not in Java yet and is never changed.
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
        ClinicalRecord record = p.getClinicalRecord();
        if (record == null) {
            record = new ClinicalRecord("CR" + p.getPatientId().substring(2), p, SystemDate.today());
        }
        new ClinicalRecordMapper(db).insert(record);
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

    // true if a patient with this patient id (case ignored) is stored
    public boolean exists(String patientId) {
        return exists("find patient " + patientId, "SELECT 1 FROM patients WHERE patient_code = ? COLLATE NOCASE", patientId);
    }
}
