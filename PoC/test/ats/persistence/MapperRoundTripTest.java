package ats.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ats.domain.ActivityLogEntry;
import ats.domain.AdministrativeStaff;
import ats.domain.Appointment;
import ats.domain.AppointmentStatus;
import ats.domain.Availability;
import ats.domain.ClinicLocation;
import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import ats.domain.Patient;
import ats.domain.Priority;
import ats.domain.Referral;
import ats.domain.ReferralStatus;
import ats.domain.Registries;
import ats.domain.Repetition;
import ats.domain.Resource;
import ats.domain.ResourceType;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import ats.domain.UserAccount;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// A. Each mapper: save objects, load them again with the DataLoader, compare ids, codes, dates,
// times, enums, NULLs and relationships. In-memory database with the real schema.
class MapperRoundTripTest {

    private static final LocalDate DEC_7 = LocalDate.of(2026, 12, 7);

    private Database db;
    private Mappers m;

    // the saved graph
    private ClinicLocation main, north;
    private MedicalSpecialty family, cardio;
    private Patient emilie, olivier;
    private HealthcareProfessional tremblay, roy;
    private AdministrativeStaff staff;
    private UserAccount admin, doctorAccount;
    private Resource ecg, nurseRole;
    private ServiceType consult, other;
    private Availability weekly, monthly;
    private TimeSlot s1, s2;
    private Referral r1;
    private Appointment confirmed, requested;
    private ActivityLogEntry logBooking, logImport;

    @BeforeEach
    void save() {
        db = SchemaFixture.installedInMemory();
        m = new Mappers(db);

        main = new ClinicLocation("Main Clinic", "1455 De Maisonneuve Blvd W", "514-555-0100");
        north = new ClinicLocation("North Clinic", null, null);
        family = new MedicalSpecialty("FM", "Family Medicine");
        cardio = new MedicalSpecialty(null, "Cardiology");
        emilie = new Patient("PT1", "Emilie", "Lavoie", "514-555-0101", LocalDate.of(1999, 1, 1), "LAVE99010101");
        olivier = new Patient("PT2", "Olivier", "Cote", null, null, null);
        tremblay = new HealthcareProfessional("HP1", "Amelie", "Tremblay", "Dr.");
        tremblay.setLicenceNumber("L-12345");
        tremblay.addSpecialty(cardio);    // main specialty first
        tremblay.addSpecialty(family);
        tremblay.addLocation(main);
        tremblay.addLocation(north);
        roy = new HealthcareProfessional("HP12", "Marc", "Roy", "Nurse");
        staff = new AdministrativeStaff("E001", "Admin", "Staff", "514-555-0199");
        admin = new UserAccount("admin", "AdministrativeStaff", staff);
        doctorAccount = new UserAccount("atremblay", "HealthcareProfessional", tremblay);
        ecg = new Resource("ECG machine", ResourceType.EQUIPMENT, 2, main);
        nurseRole = new Resource("Nurse", ResourceType.HUMAN_ROLE, 1, null);
        consult = new ServiceType("ST1", "Consultation", 30, false, family);
        consult.addProvider(tremblay);
        consult.addRequirement(ecg, 1);
        other = new ServiceType("ST2", "Cardiology consultation", 60, true, null);
        weekly = Availability.restore(tremblay, main, DEC_7, LocalDate.of(2026, 12, 18), Repetition.WEEKLY,
                Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), null, LocalTime.of(9, 0), LocalTime.of(10, 0), 30);
        monthly = Availability.restore(roy, north, DEC_7, LocalDate.of(2027, 2, 28), Repetition.MONTHLY,
                null, 15, LocalTime.of(14, 0), LocalTime.of(15, 0), 60);
        s1 = new TimeSlot("S0001", DEC_7, LocalTime.of(9, 0), LocalTime.of(9, 30), tremblay, main, weekly);
        s2 = new TimeSlot("S0002", LocalDate.of(2026, 12, 8), LocalTime.of(13, 5), LocalTime.of(13, 35), tremblay, north, null);
        r1 = new Referral("R1", LocalDate.of(2026, 11, 10), "chest pain", emilie, cardio, null, tremblay, admin, Priority.HIGH);
        confirmed = Appointment.restore("A00001", AppointmentStatus.CONFIRMED, emilie, admin, consult, tremblay, s1, r1,
                DEC_7, LocalTime.of(9, 0), LocalTime.of(9, 30), "2026-12-01 to 2026-12-31");
        confirmed.addResource(ecg);
        requested = Appointment.restore(null, AppointmentStatus.REQUESTED, olivier, admin, other, null, null, null,
                null, null, null, "in two weeks");
        logBooking = new ActivityLogEntry(LocalDateTime.of(2026, 11, 17, 10, 15, 0), "book appointment", "Appointment",
                admin, emilie);
        logImport = new ActivityLogEntry(LocalDateTime.of(2026, 11, 17, 10, 16, 42), "import availability", "TimeSlot",
                admin, null);

        db.runInTransaction(c -> {
            m.locations.insert(main);
            m.locations.insert(north);
            m.specialties.insert(family);
            m.specialties.insert(cardio);
            m.patients.insert(emilie);
            m.patients.insert(olivier);
            m.professionals.insert(tremblay);
            m.professionals.insert(roy);
            m.staff.insert(staff);
            m.users.insert(admin);
            m.users.insert(doctorAccount);
            m.resources.insert(ecg);
            m.resources.insert(nurseRole);
            m.serviceTypes.insert(consult);
            m.serviceTypes.insert(other);
            m.availabilities.insert(weekly);
            m.availabilities.insert(monthly);
            m.timeSlots.insert(s1);
            m.timeSlots.insert(s2);
            m.referrals.insert(r1);
            m.appointments.insert(confirmed);
            m.appointments.insert(requested);
            m.activityLog.insert(logBooking);
            m.activityLog.insert(logImport);
        });
    }

    @AfterEach
    void close() {
        db.close();
    }

    private Registries load() {
        return new DataLoader(db).load();
    }

    @Test
    void locationsAndSpecialties() {
        Registries reg = load();
        ClinicLocation a = reg.locations().find("main clinic");
        assertEquals(main.getDbId(), a.getDbId());
        assertEquals("1455 De Maisonneuve Blvd W", a.getAddress());
        assertEquals("514-555-0100", a.getPhone());
        ClinicLocation b = reg.locations().find("North Clinic");
        assertNull(b.getAddress());
        assertNull(b.getPhone());
        assertEquals("FM", reg.specialties().find("Family Medicine").getCode());
        assertNull(reg.specialties().find("Cardiology").getCode());
        assertEquals(cardio.getDbId(), reg.specialties().find("Cardiology").getDbId());
    }

    @Test
    void patients() {
        Registries reg = load();
        Patient p = reg.patients().find("PT1");
        assertEquals(emilie.getDbId(), p.getDbId());
        assertEquals("Emilie", p.getFirstName());
        assertEquals("Lavoie", p.getLastName());
        assertEquals("514-555-0101", p.getPhone());
        assertEquals(LocalDate.of(1999, 1, 1), p.getDateOfBirth());
        assertEquals("LAVE99010101", p.getInsuranceNumber());
        Patient q = reg.patients().find("PT2");
        assertNull(q.getPhone());
        assertNull(q.getDateOfBirth());
        assertNull(q.getInsuranceNumber());
        assertEquals(List.of("CR1|1", "CR2|2"), rows("SELECT record_number || '|' || patient_id FROM clinical_records ORDER BY id"));
        assertEquals("PT3", reg.patients().add("A", "B", null, null, null).getPatientId());
    }

    @Test
    void professionalsWithSpecialtiesAndLocationsInOrder() {
        Registries reg = load();
        HealthcareProfessional hp = reg.professionals().find("HP1");
        assertEquals(tremblay.getDbId(), hp.getDbId());
        assertSame(hp, reg.professionals().find("L-12345"));
        assertEquals("Dr.", hp.getProfession());
        assertNull(hp.getPhone());
        assertEquals(List.of(reg.specialties().find("Cardiology"), reg.specialties().find("Family Medicine")),
                List.copyOf(hp.getSpecialties()));
        assertSame(reg.specialties().find("Cardiology"), hp.getMainSpecialty());
        assertEquals(List.of(reg.locations().find("Main Clinic"), reg.locations().find("North Clinic")),
                List.copyOf(hp.getLocations()));
        HealthcareProfessional nurse = reg.professionals().find("HP12");
        assertNull(nurse.getLicenceNumber());
        assertTrue(nurse.getSpecialties().isEmpty());
        assertEquals("HP13", reg.professionals().newProfessional("X", "Y", "Dr.").getId(), "numeric, not text order");
    }

    @Test
    void staffAndUserAccounts() {
        Registries reg = load();
        UserAccount u = reg.users().find("admin");
        assertEquals(admin.getDbId(), u.getDbId());
        assertEquals("AdministrativeStaff", u.getRole());
        AdministrativeStaff s = (AdministrativeStaff) u.getPerson();
        assertEquals("E001", s.getEmployeeId());
        assertEquals("514-555-0199", s.getPhone());
        UserAccount d = reg.users().find("atremblay");
        assertEquals("HealthcareProfessional", d.getRole());
        assertSame(reg.professionals().find("HP1"), d.getPerson());
        assertEquals(List.of("ADMINISTRATIVE_STAFF", "HEALTHCARE_PROFESSIONAL"), rows("SELECT role FROM user_accounts ORDER BY id"));
    }

    @Test
    void serviceTypesResourcesAndRequirements() {
        Registries reg = load();
        ServiceType st = reg.serviceTypes().find("ST1");
        assertEquals(consult.getDbId(), st.getDbId());
        assertEquals("Consultation", st.getName());
        assertEquals(30, st.getDurationMinutes());
        assertFalse(st.isRequiresReferral());
        assertSame(reg.specialties().find("Family Medicine"), st.getSpecialty());
        assertEquals(List.of(reg.professionals().find("HP1")), st.getProviders());
        Resource r = reg.resources().find("ECG machine");
        assertEquals(ResourceType.EQUIPMENT, r.getType());
        assertEquals(2, r.getQuantity());
        assertSame(reg.locations().find("Main Clinic"), r.getLocation());
        assertEquals(1, st.getQuantityNeeded(r), "quantityNeeded is kept");
        assertSame(r, st.getRequirements().get(0).getResource());
        Resource role = reg.resources().find("Nurse");
        assertEquals(ResourceType.HUMAN_ROLE, role.getType());
        assertNull(role.getLocation());
        ServiceType st2 = reg.serviceTypes().find("ST2");
        assertTrue(st2.isRequiresReferral());
        assertNull(st2.getSpecialty());
        assertTrue(st2.getProviders().isEmpty());
    }

    @Test
    void availabilitiesAndTimeSlots() {
        Registries reg = load();
        HealthcareProfessional hp = reg.professionals().find("HP1");
        Availability w = hp.getAvailabilities().get(0);
        assertEquals(weekly.getDbId(), w.getDbId());
        assertEquals(Repetition.WEEKLY, w.getRepetition());
        assertEquals(Set.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), w.getDaysOfWeek());
        assertNull(w.getDayOfMonth());
        assertEquals(DEC_7, w.getFromDate());
        assertEquals(LocalDate.of(2026, 12, 18), w.getToDate());
        assertEquals(LocalTime.of(10, 0), w.getEndTime());
        assertTrue(w.isSpecified());
        Availability mo = reg.professionals().find("HP12").getAvailabilities().get(0);
        assertEquals(Repetition.MONTHLY, mo.getRepetition());
        assertEquals(15, mo.getDayOfMonth());
        assertTrue(mo.getDaysOfWeek().isEmpty());
        assertSame(reg.locations().find("North Clinic"), mo.getLocation());

        TimeSlot a = reg.timeSlots().find("S0001");
        assertEquals(s1.getDbId(), a.getDbId());
        assertSame(w, a.getAvailability());
        assertEquals(DEC_7, a.getDate());
        TimeSlot b = reg.timeSlots().find("S0002");
        assertNull(b.getAvailability());
        assertEquals(LocalTime.of(13, 5), b.getStartTime());
        assertEquals(LocalTime.of(13, 35), b.getEndTime());
        assertSame(reg.locations().find("North Clinic"), b.getLocation());
        assertEquals(List.of("09:00|09:30", "13:05|13:35"), rows("SELECT start_time || '|' || end_time FROM time_slots ORDER BY id"));
        assertEquals(List.of(a, b), hp.getTimeSlots());
    }

    @Test
    void referrals() {
        Registries reg = load();
        Referral r = reg.referrals().getAll().get(0);
        assertEquals(r1.getDbId(), r.getDbId());
        assertEquals("R1", r.getReferralNumber());
        assertEquals(LocalDate.of(2026, 11, 10), r.getDateIssued());
        assertEquals("chest pain", r.getClinicalReason());
        assertEquals(ReferralStatus.OPEN, r.getStatus());
        assertEquals(Priority.HIGH, r.getPriority());
        assertSame(reg.patients().find("PT1"), r.getPatient());
        assertSame(reg.professionals().find("HP1"), r.getIssuedBy());
        assertSame(reg.users().find("admin"), r.getRecordedBy());
        assertSame(reg.specialties().find("Cardiology"), r.getRequestedSpecialty());
        assertNull(r.getRequestedProfessional());
        assertEquals(List.of(r), reg.patients().find("PT1").getReferrals());
        assertSame(r, reg.patients().find("PT1").findValidReferral(reg.specialties().find("Cardiology"), null));
    }

    @Test
    void invalidReferralsAreNotStored() {
        Patient p = emilie;
        Referral noReferrer = new Referral("R2", LocalDate.of(2026, 11, 10), "x", p, cardio, null);
        PersistenceException e = assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> m.referrals.insert(noReferrer)));
        assertTrue(e.getMessage().contains("referring professional"), e.getMessage());
        Referral nothingRequested = new Referral("R3", LocalDate.of(2026, 11, 10), "x", p, null, null, tremblay, null, Priority.ROUTINE);
        assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> m.referrals.insert(nothingRequested)));
        Referral draft = new Referral("R4", LocalDate.of(2026, 11, 10), "x", p, cardio, null, tremblay, null, Priority.ROUTINE);
        draft.setStatus(ReferralStatus.DRAFT);
        assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> m.referrals.insert(draft)));
        Resource untyped = new Resource("Room 1", 1);
        assertThrows(PersistenceException.class, () -> db.runInTransaction(c -> m.resources.insert(untyped)));
        assertEquals(List.of("R1"), rows("SELECT referral_number FROM referrals"));
    }

    @Test
    void appointmentsWithAllocatedResourcesAndDerivedState() {
        Registries reg = load();
        Appointment a = reg.appointments().getConfirmed().get(0);
        assertEquals(confirmed.getDbId(), a.getDbId());
        assertEquals("A00001", a.getAppointmentNumber());
        assertEquals(AppointmentStatus.CONFIRMED, a.getStatus());
        assertEquals(DEC_7, a.getDate());
        assertEquals(LocalTime.of(9, 0), a.getStartTime());
        assertEquals(LocalTime.of(9, 30), a.getEndTime());
        assertEquals("2026-12-01 to 2026-12-31", a.getPreferredTimeFrame());
        TimeSlot slot = reg.timeSlots().find("S0001");
        assertSame(slot, a.getTimeSlot());
        assertSame(a, slot.getOccupant());
        assertFalse(slot.isAvailable());
        assertTrue(reg.timeSlots().find("S0002").isAvailable());
        Referral r = reg.referrals().getAll().get(0);
        assertSame(r, a.getReferral());
        assertEquals(List.of(a), r.getAppointments());
        Resource ecgLoaded = reg.resources().find("ECG machine");
        assertEquals(List.of(ecgLoaded), a.getResources());
        assertEquals(List.of(a), ecgLoaded.getAllocated());
        assertTrue(reg.resources().find("Nurse").getAllocated().isEmpty());

        Appointment q = reg.appointments().getAll().get(1);
        assertEquals(AppointmentStatus.REQUESTED, q.getStatus());
        assertNull(q.getAppointmentNumber());
        assertNull(q.getTimeSlot());
        assertNull(q.getProfessional());
        assertNull(q.getDate());
        assertNull(q.getEndTime());
        assertEquals("in two weeks", q.getPreferredTimeFrame());
        assertEquals("A00002", reg.appointments().peekNextAppointmentNumber());
    }

    @Test
    void activityLogEntries() {
        DataLoader loader = new DataLoader(db);
        Registries reg = loader.load();
        List<ActivityLogEntry> log = loader.loadActivityLog(reg);
        assertEquals(2, log.size());
        assertEquals(LocalDateTime.of(2026, 11, 17, 10, 15, 0), log.get(0).timestamp());
        assertEquals("book appointment", log.get(0).action());
        assertEquals("Appointment", log.get(0).recordType());
        assertSame(reg.users().find("admin"), log.get(0).performedBy());
        assertSame(reg.patients().find("PT1"), log.get(0).concerns());
        assertNull(log.get(1).concerns());
        assertEquals(List.of("2026-11-17T10:15:00", "2026-11-17T10:16:42"), rows("SELECT logged_at FROM activity_log_entries ORDER BY id"));
    }

    private List<String> rows(String sql) {
        return db.inTransaction(c -> {
            List<String> out = new java.util.ArrayList<>();
            try (var s = c.createStatement(); var r = s.executeQuery(sql)) {
                while (r.next()) {
                    out.add(r.getString(1));
                }
            }
            return out;
        });
    }
}
