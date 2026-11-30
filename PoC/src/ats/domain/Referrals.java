package ats.domain;
import java.util.ArrayList;
import java.util.List;

// this is the registry of the referals
public class Referrals {

    private final List<Referral> referrals = new ArrayList<>();
    private int counter = 0;


    // record an external referral and add it to the patient
    public Referral record(Patient p, MedicalSpecialty ms, HealthcareProfessional hp, String reason){
        if (ms == null && hp == null) {
            throw new DomainException("a referral requests a specialty, a professional or both");
        }

        Referral r = new Referral("R" + (++counter), SystemDate.today(), reason, p, ms, hp);
        referrals.add(r);
        p.addReferral(r);
        return r;
    }

    // add a stored referral (loaded from the database) and link it to its patient; no new number is used
    public void register(Referral r) {
        referrals.add(r);
        r.getPatient().addReferral(r);
        counter = Math.max(counter, Codes.number(r.getReferralNumber(), "R"));
    }

    // CO18: the next unique number R<n>. storedHighest is the highest number already stored (read in the
    // same transaction), so a referral saved by another program since start-up is not numbered twice.
    // After a failed transaction the registries are reloaded, so a number is never lost or reused.
    public String nextReferralNumber(int storedHighest) {
        counter = Math.max(counter, storedHighest) + 1;
        return "R" + counter;
    }

    // the referral with this number, or null
    public Referral find(String referralNumber) {
        for (Referral r : referrals) {
            if (r.getReferralNumber() != null && r.getReferralNumber().equalsIgnoreCase(referralNumber.trim())) {
                return r;
            }
        }
        return null;
    }

    // UC3 6b: the patient's active referrals for the same specialty or professional as the draft
    public List<Referral> similarActive(Referral draft) {
        List<Referral> result = new ArrayList<>();
        for (Referral r : draft.getPatient().getReferrals()) {
            if (r.isSimilarActiveReferral(draft)) {
                result.add(r);
            }
        }
        return result;
    }

   // get all the referrals
    public List<Referral> getAll() {
        return referrals;
    }

}