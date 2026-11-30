package ats.persistence;

import ats.domain.ClinicalRecord;
import ats.domain.Patient;
import java.util.LinkedHashMap;
import java.util.Map;

// clinical_records <-> ClinicalRecord (Dependent Mapping of Patient: PatientMapper opens the record
// with the patient). Records are never updated or deleted.
public class ClinicalRecordMapper extends Mapper {

    public ClinicalRecordMapper(Database db) {
        super(db);
    }

    public void insert(ClinicalRecord cr) {
        cr.assignDbId(insert("clinical record " + cr.getRecordNumber(),
                "INSERT INTO clinical_records(record_number, patient_id, date_opened) VALUES (?, ?, ?)",
                cr.getRecordNumber(), id(cr.getPatient(), "patient"), cr.getDateOpened()));
    }

    // also links each record to its patient (Patient.getClinicalRecord)
    public Map<Long, ClinicalRecord> loadAll(Map<Long, Patient> patients) {
        Map<Long, ClinicalRecord> result = new LinkedHashMap<>();
        query("load the clinical records", "SELECT id, record_number, patient_id, date_opened FROM clinical_records "
                + "ORDER BY id", r -> {
            ClinicalRecord cr = new ClinicalRecord(r.getString("record_number"),
                    resolve(patients, r.getLong("patient_id"), "patient"), date(r, "date_opened"));
            cr.assignDbId(r.getLong("id"));
            result.put(cr.getDbId(), cr);
        });
        return result;
    }
}
