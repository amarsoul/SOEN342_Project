package ats.persistence;

import ats.domain.AdministrativeStaff;
import ats.domain.HealthcareProfessional;
import ats.domain.Patient;
import ats.domain.Person;
import ats.domain.UserAccount;
import java.util.LinkedHashMap;
import java.util.Map;

// user_accounts <-> UserAccount. The Java role is still the Iteration II string ("AdministrativeStaff");
// the database stores the role names of the schema. A Role enum comes with log in (Phase 3a, D-08).
public class UserAccountMapper extends Mapper {

    private static final Map<String, String> TO_DB = Map.of(
            "Patient", "PATIENT",
            "AdministrativeStaff", "ADMINISTRATIVE_STAFF",
            "HealthcareProfessional", "HEALTHCARE_PROFESSIONAL",
            "ClinicAdministrator", "CLINIC_ADMINISTRATOR");

    public UserAccountMapper(Database db) {
        super(db);
    }

    static String toDbRole(String javaRole) {
        String role = TO_DB.get(javaRole);
        if (role == null) {
            throw new PersistenceException("cannot save user account: unknown role " + javaRole);
        }
        return role;
    }

    static String toJavaRole(String dbRole) {
        for (Map.Entry<String, String> e : TO_DB.entrySet()) {
            if (e.getValue().equals(dbRole)) {
                return e.getKey();
            }
        }
        throw new PersistenceException("inconsistent database: unknown role " + dbRole);
    }

    // the stored role of the account with this username (schema name, e.g. CLINIC_ADMINISTRATOR), or null
    public String roleOf(String username) {
        String[] role = {null};
        query("read the account " + username, "SELECT role FROM user_accounts WHERE username = ? COLLATE NOCASE",
                r -> role[0] = r.getString(1), username);
        return role[0];
    }

    public void insert(UserAccount u) {
        Person person = u.getPerson();
        String what = "account " + u.getUsername();
        Long patient = person instanceof Patient ? id(person, what) : null;
        Long professional = person instanceof HealthcareProfessional ? id(person, what) : null;
        Long staff = person instanceof AdministrativeStaff ? id(person, what) : null;
        u.assignDbId(insert("user " + what,
                "INSERT INTO user_accounts(username, role, patient_id, professional_id, staff_id) VALUES (?, ?, ?, ?, ?)",
                u.getUsername(), toDbRole(u.getRole()), patient, professional, staff));
    }

    public Map<Long, UserAccount> loadAll(Map<Long, Patient> patients, Map<Long, HealthcareProfessional> professionals,
                                          Map<Long, AdministrativeStaff> staff) {
        Map<Long, UserAccount> result = new LinkedHashMap<>();
        query("load the user accounts", "SELECT id, username, role, patient_id, professional_id, staff_id "
                + "FROM user_accounts ORDER BY id", r -> {
            Person person = resolveOrNull(patients, r, "patient_id", "patient");
            if (person == null) {
                person = resolveOrNull(professionals, r, "professional_id", "professional");
            }
            if (person == null) {
                person = resolveOrNull(staff, r, "staff_id", "staff member");
            }
            if (person == null) {
                throw new PersistenceException("inconsistent database: account " + r.getString("username") + " has no person");
            }
            UserAccount u = new UserAccount(r.getString("username"), toJavaRole(r.getString("role")), person);
            u.assignDbId(r.getLong("id"));
            result.put(u.getDbId(), u);
        });
        return result;
    }
}
