package ats.persistence;

import ats.domain.ClinicalRecord;
import ats.domain.Patient;
import ats.domain.SystemDate;
import java.util.LinkedHashMap;
import java.util.Map;

// patients <-> Patient. Dependent Mapping: the patient's clinical record (Has, 1..1) is opened
// with it (ClinicalRecordMapper). Task 10: patients.address is mapped to Patient.address (optional).
public class PatientMapper extends Mapper {

    public PatientMapper(Database db) {
        super(db);
    }

    public void insert(Patient p) {
        String what = "patient " + p.getPatientId();
        long id = insert(what,
                "INSERT INTO patients(patient_code, first_name, last_name, phone, date_of_birth, address, insurance_number) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                p.getPatientId(), p.getFirstName(), p.getLastName(), p.getPhone(), p.getDateOfBirth(), p.getAddress(),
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
                + "insurance_number, address FROM patients ORDER BY id", r -> {
            Patient p = new Patient(r.getString("patient_code"), r.getString("first_name"), r.getString("last_name"),
                    r.getString("phone"), date(r, "date_of_birth"), r.getString("insurance_number"), r.getString("address"));
            p.assignDbId(r.getLong("id"));
            result.put(p.getDbId(), p);
        });
        return result;
    }

    public long count() {
        return queryLong("count the patients", "SELECT COUNT(*) FROM patients");
    }

    // Register Patient: the highest PT<number> stored (0 if none). Read inside the write transaction, so a
    // patient saved by another program is counted.
    public int highestNumber() {
        return (int) queryLong("read the patient numbers", "SELECT COALESCE(MAX(CAST(SUBSTR(patient_code, 3) "
                + "AS INTEGER)), 0) FROM patients WHERE patient_code GLOB 'PT[0-9]*'");
    }

    // Register Patient: the patient id of the stored patient with this health insurance number (case and
    // surrounding spaces ignored), or null
    public String findByInsuranceNumber(String insuranceNumber) {
        String[] code = {null};
        query("find the insurance number", "SELECT patient_code FROM patients WHERE TRIM(insurance_number) = TRIM(?) "
                + "COLLATE NOCASE ORDER BY id LIMIT 1", r -> code[0] = r.getString(1), insuranceNumber);
        return code[0];
    }

    // true if a patient with this patient id (case ignored) is stored
    public boolean exists(String patientId) {
        return exists("find patient " + patientId, "SELECT 1 FROM patients WHERE patient_code = ? COLLATE NOCASE", patientId);
    }
}
