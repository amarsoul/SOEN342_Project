package ats.persistence;

import ats.domain.Consultation;
import ats.domain.Diagnosis;

// diagnoses <-> Diagnosis (CO9; composition of Consultation, ON DELETE CASCADE)
public class DiagnosisMapper extends Mapper {

    public DiagnosisMapper(Database db) {
        super(db);
    }

    public void insert(Diagnosis d) {
        d.assignDbId(insert("diagnosis " + d.getCode(),
                "INSERT INTO diagnoses(consultation_id, code, description) VALUES (?, ?, ?)",
                id(d.getConsultation(), "consultation"), d.getCode(), d.getDescription()));
    }

    // restores the diagnoses in the order they were recorded and adds them to their consultations
    public void loadAll(java.util.Map<Long, Consultation> consultations) {
        query("load the diagnoses", "SELECT id, consultation_id, code, description FROM diagnoses ORDER BY id", r -> {
            Consultation c = resolve(consultations, r.getLong("consultation_id"), "consultation");
            Diagnosis d = new Diagnosis(c, r.getString("code"), r.getString("description"));
            d.assignDbId(r.getLong("id"));
            c.addDiagnosis(d);
        });
    }
}
