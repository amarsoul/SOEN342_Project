package ats.domain;

// What an iCal export selects (Iteration III requirements, iCal Integration): exactly ONE of a clinic healthcare
// professional, a patient or a type of referral. The constructor is private, so a selection can only
// be made by one of the three factories and always has exactly one filter.
public final class CalendarExportSelection {

    public enum Mode { PROFESSIONAL, PATIENT, REFERRAL_TYPE }

    private final Mode mode;
    private final String id;                    // professional or patient identifier (null for REFERRAL_TYPE)
    private final ReferralType referralType;    // only for REFERRAL_TYPE

    private CalendarExportSelection(Mode mode, String id, ReferralType referralType) {
        this.mode = mode;
        this.id = id;
        this.referralType = referralType;
    }

    // a clinic professional, by professional id (HP1) or licence number
    public static CalendarExportSelection byProfessional(String professionalId) {
        return new CalendarExportSelection(Mode.PROFESSIONAL, required(professionalId, "professional id (for example HP1)"),
                null);
    }

    // a patient, by patient id (PT1)
    public static CalendarExportSelection byPatient(String patientId) {
        return new CalendarExportSelection(Mode.PATIENT, required(patientId, "patient id (for example PT1)"), null);
    }

    public static CalendarExportSelection byReferralType(ReferralType type) {
        if (type == null) {
            throw new DomainException("give the referral type: INTERNAL or EXTERNAL");
        }
        return new CalendarExportSelection(Mode.REFERRAL_TYPE, null, type);
    }

    private static String required(String value, String what) {
        if (value == null || value.isBlank()) {
            throw new DomainException("give the " + what);
        }
        return value.trim();
    }

    public Mode getMode() {
        return mode;
    }

    // the professional id (PROFESSIONAL) or patient id (PATIENT); null for REFERRAL_TYPE
    public String getId() {
        return id;
    }

    // the referral type (REFERRAL_TYPE); null otherwise
    public ReferralType getReferralType() {
        return referralType;
    }

    // for the console summary (never written into a calendar file)
    public String describe() {
        return switch (mode) {
            case PROFESSIONAL -> "professional " + id;
            case PATIENT -> "patient " + id;
            case REFERRAL_TYPE -> referralType + " referrals";
        };
    }

    @Override
    public String toString() {
        return describe();
    }
}
