package ats.controller;

import ats.domain.DomainException;
import java.util.List;

// UC3 extension 6b: the patient already has an active referral for the same specialty (or professional).
// It is a warning, not a refusal: the draft is kept and the professional either cancels it (CO19) or
// submits it anyway with submitReferral(true). The referrals are listed as ReferralView, so the clinical
// reason of a referral the professional may not read is not shown.
public class ReferralWarning extends DomainException {

    private final List<ReferralView> activeReferrals;

    public ReferralWarning(List<ReferralView> activeReferrals) {
        super(message(activeReferrals));
        this.activeReferrals = List.copyOf(activeReferrals);
    }

    public List<ReferralView> getActiveReferrals() {
        return activeReferrals;
    }

    private static String message(List<ReferralView> active) {
        StringBuilder s = new StringBuilder("the patient already has an active referral for this request:");
        for (ReferralView r : active) {
            s.append("\n    ").append(r.description());
        }
        s.append("\n  Submit it anyway, or cancel the new referral.");
        return s.toString();
    }
}
