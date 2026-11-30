package ats.controller;

import ats.TestApp;
import ats.domain.Priority;
import java.nio.file.Path;
import java.time.LocalDate;

// Shared set-up of the Phase 3b tests (synthetic sample data only). "Today" is Monday 2026-11-30, 09:05.
// After the CSV import: HP1 Amelie Tremblay (Family Medicine, ST1), HP2 Marc Bouchard (Cardiology, ST2,
// slot S0011 on 2026-12-01 10:00-11:00), HP3 Sophie Gagnon (Primary Care, ST3), HP4 Nadia Haddad
// (Dermatology, no service type), HP5 David Roy (Orthopedics). Accounts: admin (seeded staff),
// atremblay (HP1) and mbouchard (HP2), created by admin. No referral and no external physician yet.
final class Desk {

    static final LocalDate DEC_1 = LocalDate.of(2026, 12, 1);
    static final LocalDate NOV_20 = LocalDate.of(2026, 11, 20);
    static final String BOUCHARD_SLOT = "S0011";

    private Desk() {
    }

    // a fresh file as described above; the current user is admin
    static TestApp open(Path file) {
        TestApp app = Clinic.open(file);
        app.importSample();
        app.console.createProfessionalAccount("HP1", "atremblay");
        app.console.createProfessionalAccount("HP2", "mbouchard");
        return app;
    }

    // restarts the program on the same file and works as username
    static TestApp restart(TestApp app, String username) {
        app.close();
        TestApp again = Clinic.open(app.file);
        if (!username.equals("admin")) {
            again.console.switchUser(username);
        }
        return again;
    }

    // UC3 by the current user: CO14, CO15 and/or CO16, CO17, CO18; returns the message of CO18
    static String issue(TestApp app, String patientId, String specialty, String professionalId, String reason,
                        Priority priority) {
        app.console.startReferral(patientId);
        if (specialty != null) {
            app.console.setRequestedSpecialty(specialty);
        }
        if (professionalId != null) {
            app.console.setRequestedProfessional(professionalId);
        }
        app.console.enterReferralDetails(reason, priority);
        return app.console.submitReferral();
    }

    // a referral to Cardiology from Dr. Louise Bergeron (licence QC-12345), received on 2026-11-20
    static Console.ExternalReferral fromBergeron(String patientId, String specialty, String professionalId) {
        return new Console.ExternalReferral(patientId, "QC-12345", "Louise", "Bergeron", "200 Rue Principale, Laval",
                specialty, professionalId, "Palpitations and shortness of breath", Priority.URGENT, NOV_20);
    }
}
