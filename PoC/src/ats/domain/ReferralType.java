package ats.domain;

import java.util.Locale;

// The "type of referral" of the iCal export (Iteration III requirements, iCal Integration). The model has no
// referral-type attribute, so the type is derived from who issued the referral (team assumption, to
// confirm): INTERNAL = issued by a clinic healthcare professional (UC3), EXTERNAL = issued by an
// external physician and recorded by administrative staff (HealthcareProfessional.isExternal()).
public enum ReferralType {
    INTERNAL,
    EXTERNAL;

    public static ReferralType of(Referral r) {
        return r.getIssuedBy().isExternal() ? EXTERNAL : INTERNAL;
    }

    // INTERNAL or EXTERNAL, case ignored
    public static ReferralType parse(String text) {
        String t = text == null ? "" : text.trim().toUpperCase(Locale.ROOT);
        for (ReferralType type : values()) {
            if (type.name().equals(t)) {
                return type;
            }
        }
        throw new DomainException("the referral type must be INTERNAL (issued by a clinic professional) or EXTERNAL "
                + "(issued by an external physician)" + (t.isEmpty() ? "" : ", not " + text.trim()));
    }
}
