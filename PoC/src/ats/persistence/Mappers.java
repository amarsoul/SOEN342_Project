package ats.persistence;

// the Data Mappers of one database, created together (one per aggregate, ARCHITECTURE-PROPOSAL.md section 4.2)
public final class Mappers {

    public final LocationMapper locations;
    public final SpecialtyMapper specialties;
    public final PatientMapper patients;
    public final ProfessionalMapper professionals;
    public final StaffMapper staff;
    public final UserAccountMapper users;
    public final ServiceTypeMapper serviceTypes;
    public final ResourceMapper resources;
    public final AvailabilityMapper availabilities;
    public final TimeSlotMapper timeSlots;
    public final ReferralMapper referrals;
    public final AppointmentMapper appointments;
    public final WaitingListMapper waitingList;
    public final ActivityLogMapper activityLog;
    public final ClinicalRecordMapper clinicalRecords;
    public final ConsultationMapper consultations;
    public final DiagnosisMapper diagnoses;

    public Mappers(Database db) {
        locations = new LocationMapper(db);
        specialties = new SpecialtyMapper(db);
        patients = new PatientMapper(db);
        professionals = new ProfessionalMapper(db);
        staff = new StaffMapper(db);
        users = new UserAccountMapper(db);
        serviceTypes = new ServiceTypeMapper(db);
        resources = new ResourceMapper(db);
        availabilities = new AvailabilityMapper(db);
        timeSlots = new TimeSlotMapper(db);
        referrals = new ReferralMapper(db);
        appointments = new AppointmentMapper(db);
        waitingList = new WaitingListMapper(db);
        activityLog = new ActivityLogMapper(db);
        clinicalRecords = new ClinicalRecordMapper(db);
        consultations = new ConsultationMapper(db);
        diagnoses = new DiagnosisMapper(db);
    }
}
