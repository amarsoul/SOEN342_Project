package ats.domain;

// the roles of the user accounts (schema user_accounts.role, OPEN-DECISIONS.md D-08).
// UserAccount keeps the Iteration II role string ("AdministrativeStaff"); Role is derived from it.
public enum Role {
    PATIENT("Patient"),
    ADMINISTRATIVE_STAFF("AdministrativeStaff"),
    HEALTHCARE_PROFESSIONAL("HealthcareProfessional"),
    CLINIC_ADMINISTRATOR("ClinicAdministrator");

    private final String accountRole;

    Role(String accountRole) {
        this.accountRole = accountRole;
    }

    // the role string stored in UserAccount
    public String accountRole() {
        return accountRole;
    }

    public static Role of(String accountRole) {
        for (Role r : values()) {
            if (r.accountRole.equals(accountRole)) {
                return r;
            }
        }
        throw new DomainException("unknown role " + accountRole);
    }

    // staff work: booking, availability, CSV, arrival, creating accounts
    public boolean isAdministrative() {
        return this == ADMINISTRATIVE_STAFF || this == CLINIC_ADMINISTRATOR;
    }
}
