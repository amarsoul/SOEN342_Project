package ats.persistence;

import ats.domain.AdministrativeStaff;
import ats.domain.ClinicLocation;
import ats.domain.MedicalSpecialty;
import ats.domain.Patient;
import ats.domain.Registries;
import ats.domain.ServiceType;
import ats.domain.UserAccount;
import java.time.LocalDate;

// The starting data that Menu.main used to create in memory on every run (Iteration II):
// the main clinic, 3 specialties, 3 service types, 3 patients and the administrative staff account.
// It is written ONLY into a database whose schema was installed in the same transaction, so an
// existing database (even an empty one) is never seeded again, overwritten or reset.
// Deferred (D-08, D-10): one account per role and a demo referral need log in (Phase 3a) and a
// valid referring professional (Phase 3b); they are not created here.
public final class Seeder {

    public enum Outcome { NEW_DATABASE_SEEDED, EXISTING_DATABASE }

    private final Mappers m;

    private Seeder(Database db) {
        this.m = new Mappers(db);
    }

    // installs the schema and the seed on an empty database (one transaction: both or nothing),
    // or checks the schema of an existing one. An incompatible database throws PersistenceException.
    public static Outcome initialize(Database db) {
        return db.inTransaction(c -> {
            if (new SchemaInstaller(db).ensureSchema() == SchemaInstaller.Result.INSTALLED) {
                new Seeder(db).seed();
                return Outcome.NEW_DATABASE_SEEDED;
            }
            return Outcome.EXISTING_DATABASE;
        });
    }

    // Demo set-up for Menu --setup-clinic-admin: a Clinic Administrator account (CO35, CO36 need one, and
    // no operation creates it). It is a new administrative staff member "Clinic Administrator" with the
    // next E<n> employee number and an account with role CLINIC_ADMINISTRATOR, in one transaction.
    // Returns false if that username is already a Clinic Administrator; any other existing account with
    // the name is refused. Like --user, this is a development convenience, not authentication.
    public static boolean addClinicAdministrator(Database db, String username) {
        String name = username == null ? "" : username.trim();
        if (!name.matches("[A-Za-z0-9._-]{3,30}")) {
            throw new PersistenceException("a username has 3 to 30 letters, digits, '.', '_' or '-'");
        }
        return db.inTransaction(c -> {
            Mappers m = new Mappers(db);
            String role = m.users.roleOf(name);
            if ("CLINIC_ADMINISTRATOR".equals(role)) {
                return false;
            }
            if (role != null) {
                throw new PersistenceException("the username " + name + " is already used by a " + role + " account");
            }
            AdministrativeStaff person = new AdministrativeStaff("E" + String.format("%03d", m.staff.highestEmployeeNumber() + 1),
                    "Clinic", "Administrator");
            m.staff.insert(person);
            m.users.insert(new UserAccount(name, "ClinicAdministrator", person));
            return true;
        });
    }

    private void seed() {
        Registries seed = new Registries();
        ClinicLocation main = seed.locations().add("Main Clinic", "1455 De Maisonneuve Blvd W, Montreal", "514-555-0100");
        seed.serviceTypes().add("Family medicine consultation", 30, false, seed.specialties().findOrCreate("Family Medicine"));
        seed.serviceTypes().add("Cardiology consultation", 60, true, seed.specialties().findOrCreate("Cardiology"));
        seed.serviceTypes().add("Primary care assessment", 30, false, seed.specialties().findOrCreate("Primary Care"));
        seed.patients().add("Emilie", "Lavoie", "514-555-0101", LocalDate.of(1999, 1, 1), "LAVE99010101");
        seed.patients().add("Olivier", "Cote", "514-555-0102", LocalDate.of(1985, 6, 15), "COTO85061502");
        seed.patients().add("Thomas", "Girard", "514-555-0104", LocalDate.of(1992, 8, 24), "GIRT92082403");
        AdministrativeStaff staff = new AdministrativeStaff("E001", "Admin", "Staff");
        UserAccount admin = new UserAccount("admin", "AdministrativeStaff", staff);

        m.locations.insert(main);
        for (MedicalSpecialty ms : seed.specialties().getAll()) {
            m.specialties.insert(ms);
        }
        for (ServiceType st : seed.serviceTypes().getAll()) {
            m.serviceTypes.insert(st);
        }
        for (Patient p : seed.patients().getAll()) {
            m.patients.insert(p);
        }
        m.staff.insert(staff);
        m.users.insert(admin);
    }
}
