package ats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.TestApp;
import ats.domain.Appointment;
import ats.domain.DomainException;
import ats.domain.Priority;
import ats.domain.Referral;
import ats.domain.ReferralStatus;
import ats.domain.Repetition;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// UC1 with referrals: ST2 Cardiology (referral required) can be booked with a valid internal (UC3) or
// external referral, the referral is stored with the appointment and becomes Scheduled, the referral is
// checked again in SQLite inside the booking transaction, and everything survives a restart.
class ReferralBookingTest {

    private static final String LINK = "SELECT a.appointment_number || '|' || p.patient_code || '|' "
            + "|| COALESCE(r.referral_number, '-') || '|' || COALESCE(r.status, '-') FROM appointments a "
            + "JOIN patients p ON p.id = a.patient_id LEFT JOIN referrals r ON r.id = a.referral_id ORDER BY a.id";

    @TempDir
    Path tmp;
    private Path file;
    private TestApp app;

    @BeforeEach
    void start() {
        file = tmp.resolve("ats.db");
        app = Desk.open(file);
    }

    @AfterEach
    void stop() {
        app.close();
        Clinic.reset();
        TestApp.assertIntegrity(file);
    }

    // CO2-CO4 for ST2 on 2026-12-01 with Dr. Bouchard's slot; returns the details or the refusal
    private String selectCardiology(String patientId) {
        app.console.startNewBooking(patientId);
        app.console.specifyService("ST2", Desk.DEC_1, Desk.DEC_1);
        try {
            return app.console.selectTimeSlot(Desk.BOUCHARD_SLOT);
        } catch (DomainException e) {
            app.console.cancelBooking();
            return "refused: " + e.getMessage();
        }
    }

    private void issueAsTremblay(String patientId, String specialty, String professionalId) {
        app.console.switchUser("atremblay");
        Desk.issue(app, patientId, specialty, professionalId, "Chest pain on exertion", Priority.HIGH);
        app.console.switchUser("admin");
    }

    @Test
    void cardiologyCannotBeBookedWithoutAReferral() {
        assertEquals("refused: referral required, none found", selectCardiology("PT1"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertTrue(app.reg().timeSlots().find(Desk.BOUCHARD_SLOT).isAvailable());
    }

    @Test
    void cardiologyIsBookedWithAnInternalReferralThatBecomesScheduled() {
        issueAsTremblay("PT1", "Cardiology", null);
        String details = selectCardiology("PT1");
        assertTrue(details.contains("Referral: R1, priority HIGH, from Am\u00e9lie Tremblay"), details);
        assertEquals("A00001", app.console.confirmAppointment());
        assertEquals(List.of("A00001|PT1|R1|SCHEDULED"), app.rows(LINK));
        assertEquals(ReferralStatus.SCHEDULED, app.reg().referrals().find("R1").getStatus());

        app = Desk.restart(app, "admin");
        Appointment a = app.reg().appointments().find("A00001");
        Referral r1 = app.reg().referrals().find("R1");
        assertSame(r1, a.getReferral());
        assertEquals(List.of(a), r1.getAppointments());
        assertSame(app.reg().professionals().find("HP1"), r1.getIssuedBy());
        assertEquals(ReferralStatus.SCHEDULED, r1.getStatus());

        // a Scheduled referral is still valid (an active referral may result in several appointments)
        app.console.startAvailability("HP2");
        app.console.specifyAvailability("Main Clinic", LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8),
                Repetition.DAILY, Set.of(), null, LocalTime.of(10, 0), LocalTime.of(11, 0), 60);
        assertEquals(1, app.console.confirmAvailability());
        assertEquals("A00002", app.book("PT1", "ST2", LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8), "S0015"));
        assertEquals(List.of("A00001|PT1|R1|SCHEDULED", "A00002|PT1|R1|SCHEDULED"), app.rows(LINK));
    }

    @Test
    void cardiologyIsBookedWithAnExternalReferral() {
        app.console.recordExternalReferral(Desk.fromBergeron("PT2", "Cardiology", null));
        String details = selectCardiology("PT2");
        assertTrue(details.contains("Referral: R1, priority URGENT, from external physician Louise Bergeron"), details);
        assertEquals("A00001", app.console.confirmAppointment());
        assertEquals(List.of("A00001|PT2|R1|SCHEDULED"), app.rows(LINK));

        app = Desk.restart(app, "admin");
        Referral r1 = app.reg().referrals().find("R1");
        assertSame(r1, app.reg().appointments().find("A00001").getReferral());
        assertTrue(r1.getIssuedBy().isExternal());
    }

    @Test
    void referralOfAnotherPatientIsNotAccepted() {
        issueAsTremblay("PT1", "Cardiology", null);
        assertEquals("refused: referral required, none found", selectCardiology("PT2"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void referralForAnotherSpecialtyOrProfessionalIsNotAccepted() {
        issueAsTremblay("PT1", "Dermatology", null);
        issueAsTremblay("PT1", null, "HP1");   // Dr. Tremblay is not the cardiologist of the slot
        assertEquals("refused: referral required, none found", selectCardiology("PT1"));

        issueAsTremblay("PT1", null, "HP2");   // a referral to Dr. Bouchard himself is enough
        assertTrue(selectCardiology("PT1").contains("Referral: R3"));
        app.console.confirmAppointment();
        assertEquals(List.of("A00001|PT1|R3|SCHEDULED"), app.rows(LINK));
        assertEquals(List.of("R1|OPEN", "R2|OPEN", "R3|SCHEDULED"),
                app.rows("SELECT referral_number || '|' || status FROM referrals ORDER BY id"));
    }

    @Test
    void cancelledOrCompletedReferralsAreNotAccepted() {
        issueAsTremblay("PT1", "Cardiology", null);
        Clinic.exec(file, "UPDATE referrals SET status = 'CANCELLED'");
        app = Desk.restart(app, "admin");
        assertEquals("refused: referral required, none found", selectCardiology("PT1"));
        Clinic.exec(file, "UPDATE referrals SET status = 'COMPLETED'");
        app = Desk.restart(app, "admin");
        assertEquals("refused: referral required, none found", selectCardiology("PT1"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
    }

    @Test
    void bookingChecksTheReferralAgainInTheDatabase() {
        issueAsTremblay("PT1", "Cardiology", null);
        assertTrue(selectCardiology("PT1").contains("Referral: R1"));
        Clinic.exec(file, "UPDATE referrals SET status = 'CANCELLED' WHERE referral_number = 'R1'");   // another program

        assertEquals("referral R1 is no longer valid",
                assertThrows(DomainException.class, () -> app.console.confirmAppointment()).getMessage());
        assertEquals(0, app.count("SELECT COUNT(*) FROM appointments"));
        assertEquals(0, app.count("SELECT COUNT(*) FROM activity_log_entries WHERE action = 'book appointment'"));
        assertEquals("CANCELLED", app.rows("SELECT status FROM referrals").get(0));
        assertEquals(ReferralStatus.CANCELLED, app.reg().referrals().find("R1").getStatus(), "memory was reloaded");
        assertTrue(app.reg().timeSlots().find(Desk.BOUCHARD_SLOT).isAvailable());
    }

    @Test
    void referralFromAnotherProgramIsUsableAfterItsRestartAndServicesWithoutReferralAreUnchanged() {
        TestApp second = TestApp.start(file);   // a second program on the same database
        try {
            ats.domain.SystemDate.setToday(Clinic.NOV_30);   // TestApp.start sets its own date
            second.console.recordExternalReferral(Desk.fromBergeron("PT1", null, "HP2"));
        } finally {
            second.close();
        }
        assertEquals("refused: referral required, none found", selectCardiology("PT1"),
                "this program loaded its data before the referral was recorded");
        app = Desk.restart(app, "admin");
        assertTrue(selectCardiology("PT1").contains("Referral: R1"));
        app.console.confirmAppointment();

        assertEquals("A00002", app.book("PT3", "ST1", Clinic.NOV_30, Clinic.NOV_30, "S0009"));
        assertNull(app.reg().appointments().find("A00002").getReferral());
        assertEquals(List.of("A00001|PT1|R1|SCHEDULED", "A00002|PT3|-|-"), app.rows(LINK));
    }
}
