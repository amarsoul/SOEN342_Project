package ats.persistence;

import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import ats.domain.Patient;
import ats.domain.Priority;
import ats.domain.Referral;
import ats.domain.ReferralStatus;
import ats.domain.UserAccount;
import java.util.LinkedHashMap;
import java.util.Map;

// referrals <-> Referral. Only submitted referrals are stored (D-19): a Draft is refused, and so is a
// referral without its referring professional (OCL rule 2), its priority, or a requested specialty or
// professional (OCL rule 3). UC3 (CO18) and Record External Referral insert them; CO5 and Confirm Pending
// Appointment schedule them.
public class ReferralMapper extends Mapper {

    public ReferralMapper(Database db) {
        super(db);
    }

    public void insert(Referral r) {
        String what = "referral " + r.getReferralNumber();
        if (r.getStatus() == ReferralStatus.DRAFT) {
            throw new PersistenceException("cannot save " + what + ": a draft referral is not stored");
        }
        if (r.getIssuedBy() == null) {
            throw new PersistenceException("cannot save " + what + ": the referring professional is missing (OCL rule 2)");
        }
        if (r.getRequestedSpecialty() == null && r.getRequestedProfessional() == null) {
            throw new PersistenceException("cannot save " + what + ": it requests no specialty and no professional (OCL rule 3)");
        }
        if (r.getPriority() == null) {
            throw new PersistenceException("cannot save " + what + ": the priority is missing");
        }
        r.assignDbId(insert(what,
                "INSERT INTO referrals(referral_number, patient_id, issued_by_professional_id, recorded_by_user_id, "
                        + "requested_specialty_id, requested_professional_id, clinical_reason, priority, status, date_issued) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                r.getReferralNumber(), id(r.getPatient(), "patient"), id(r.getIssuedBy(), "referring professional"),
                idOrNull(r.getRecordedBy(), "user account"), idOrNull(r.getRequestedSpecialty(), "specialty"),
                idOrNull(r.getRequestedProfessional(), "professional"), r.getClinicalReason(), r.getPriority(),
                r.getStatus(), r.getDateIssued()));
    }

    // CO5: the referral becomes Scheduled. Returns false if the stored referral is no longer usable
    // (not Open or Scheduled), for example because another program cancelled it.
    // true if the stored referral is still Open or Scheduled (Reschedule: checked, not changed)
    public boolean isActive(Referral r) {
        return exists("check referral " + r.getReferralNumber(), "SELECT 1 FROM referrals WHERE id = ? "
                + "AND status IN ('OPEN', 'SCHEDULED')", id(r, r.getReferralNumber()));
    }

    public boolean markScheduled(Referral r) {
        String what = "schedule referral " + r.getReferralNumber();
        long id = id(r, r.getReferralNumber());
        if (!exists(what, "SELECT 1 FROM referrals WHERE id = ? AND status IN ('OPEN', 'SCHEDULED')", id)) {
            return false;
        }
        execute(what, "UPDATE referrals SET status = 'SCHEDULED' WHERE id = ? AND status = 'OPEN'", id);
        return true;
    }

    // the highest stored R<n> number (0 if none); read inside the CO18 / Record External Referral transaction
    public int highestNumber() {
        return (int) queryLong("read the referral numbers", "SELECT COALESCE(MAX(CAST(SUBSTR(referral_number, 2) "
                + "AS INTEGER)), 0) FROM referrals WHERE referral_number GLOB 'R[0-9]*'");
    }

    public Map<Long, Referral> loadAll(Map<Long, Patient> patients, Map<Long, HealthcareProfessional> professionals,
                                       Map<Long, MedicalSpecialty> specialties, Map<Long, UserAccount> users) {
        Map<Long, Referral> result = new LinkedHashMap<>();
        query("load the referrals", "SELECT id, referral_number, patient_id, issued_by_professional_id, recorded_by_user_id, "
                + "requested_specialty_id, requested_professional_id, clinical_reason, priority, status, date_issued "
                + "FROM referrals ORDER BY id", r -> {
            Referral ref = Referral.restore(r.getString("referral_number"), date(r, "date_issued"),
                    r.getString("clinical_reason"), resolve(patients, r.getLong("patient_id"), "patient"),
                    resolveOrNull(specialties, r, "requested_specialty_id", "specialty"),
                    resolveOrNull(professionals, r, "requested_professional_id", "professional"),
                    resolve(professionals, r.getLong("issued_by_professional_id"), "professional"),
                    resolveOrNull(users, r, "recorded_by_user_id", "user account"),
                    enumValue(Priority.class, r.getString("priority"), "priority"),
                    enumValue(ReferralStatus.class, r.getString("status"), "referral status"));
            ref.assignDbId(r.getLong("id"));
            result.put(ref.getDbId(), ref);
        });
        return result;
    }
}
