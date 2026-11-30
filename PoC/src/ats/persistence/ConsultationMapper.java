package ats.persistence;

import ats.domain.Appointment;
import ats.domain.ClinicalRecord;
import ats.domain.Consultation;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;

// consultations <-> Consultation (UC2, CO7-CO13). Each UPDATE names only its own columns and only
// touches an underway consultation (end_time IS NULL), so a consultation completed by another
// program is never changed; the caller gets false and the transaction is rolled back.
public class ConsultationMapper extends Mapper {

    public ConsultationMapper(Database db) {
        super(db);
    }

    // CO7. UNIQUE(appointment_id): at most one consultation per appointment
    public void insert(Consultation c) {
        c.assignDbId(insert("consultation of appointment " + c.getAppointment().getAppointmentNumber(),
                "INSERT INTO consultations(appointment_id, clinical_record_id, consultation_date, start_time, end_time, "
                        + "observations, treatment_recommendations, follow_up_requirements) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id(c.getAppointment(), "appointment"), id(c.getClinicalRecord(), "clinical record"), c.getDate(),
                c.getStartTime(), c.getEndTime(), c.getObservations(), c.getTreatmentRecommendations(),
                c.getFollowUpRequirements()));
    }

    // true if any consultation (from this or another program) is stored for a
    public boolean existsFor(Appointment a) {
        return exists("check the consultation of " + a.getAppointmentNumber(),
                "SELECT 1 FROM consultations WHERE appointment_id = ?", id(a, "appointment"));
    }

    public boolean isUnderway(Consultation c) {
        return exists("check the consultation", "SELECT 1 FROM consultations WHERE id = ? AND end_time IS NULL",
                id(c, "consultation"));
    }

    // CO8
    public boolean updateObservations(Consultation c, String observations) {
        return execute("save the observations", "UPDATE consultations SET observations = ? "
                + "WHERE id = ? AND end_time IS NULL", observations, id(c, "consultation")) == 1;
    }

    // CO10: null means "keep the value stored in the database", so a field this program left blank
    // never overwrites what another program saved in the meantime
    public boolean updateRecommendations(Consultation c, String treatment, String followUp) {
        return execute("save the recommendations", "UPDATE consultations "
                + "SET treatment_recommendations = COALESCE(?, treatment_recommendations), "
                + "follow_up_requirements = COALESCE(?, follow_up_requirements) WHERE id = ? AND end_time IS NULL",
                treatment, followUp, id(c, "consultation")) == 1;
    }

    // the stored {treatment recommendations, follow-up requirements}; read in the CO10 transaction
    public String[] findRecommendations(Consultation c) {
        String[] result = new String[2];
        query("read the recommendations", "SELECT treatment_recommendations, follow_up_requirements "
                + "FROM consultations WHERE id = ?", r -> {
            result[0] = r.getString("treatment_recommendations");
            result[1] = r.getString("follow_up_requirements");
        }, id(c, "consultation"));
        return result;
    }

    // CO13: false if the consultation is no longer underway in the database
    public boolean end(Consultation c, LocalTime endTime) {
        return execute("end the consultation", "UPDATE consultations SET end_time = ? WHERE id = ? AND end_time IS NULL",
                endTime, id(c, "consultation")) == 1;
    }

    // restores the consultations and adds them to their clinical records and appointments
    public Map<Long, Consultation> loadAll(Map<Long, ClinicalRecord> records, Map<Long, Appointment> appointments) {
        Map<Long, Consultation> result = new LinkedHashMap<>();
        query("load the consultations", "SELECT id, appointment_id, clinical_record_id, consultation_date, start_time, "
                + "end_time, observations, treatment_recommendations, follow_up_requirements FROM consultations ORDER BY id",
                r -> {
            ClinicalRecord cr = resolve(records, r.getLong("clinical_record_id"), "clinical record");
            Appointment a = resolve(appointments, r.getLong("appointment_id"), "appointment");
            if (a.getPatient() != cr.getPatient()) {
                throw new PersistenceException("inconsistent database: consultation " + r.getLong("id")
                        + " is in the clinical record of another patient than its appointment");
            }
            Consultation c = Consultation.restore(cr, a, date(r, "consultation_date"), time(r, "start_time"),
                    time(r, "end_time"), r.getString("observations"), r.getString("treatment_recommendations"),
                    r.getString("follow_up_requirements"));
            c.assignDbId(r.getLong("id"));
            cr.add(c);
            result.put(c.getDbId(), c);
        });
        return result;
    }
}
