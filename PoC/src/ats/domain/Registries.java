package ats.domain;

// all the registries of one running program. They are the identity maps of the database:
// one Java object per stored row, so the == comparisons of the domain keep working.
public class Registries {

    private final ClinicLocations locations = new ClinicLocations();
    private final MedicalSpecialties specialties = new MedicalSpecialties();
    private final Patients patients = new Patients();
    private final HealthcareProfessionals professionals = new HealthcareProfessionals();
    private final UserAccounts users = new UserAccounts();
    private final ServiceTypes serviceTypes = new ServiceTypes();
    private final Resources resources = new Resources();
    private final TimeSlots timeSlots = new TimeSlots();
    private final Referrals referrals = new Referrals();
    private final Appointments appointments = new Appointments();
    private final ActivityLog activityLog = new ActivityLog();
    // every stored waiting list entry, whatever its status (Phase 3c)
    private final WaitingList waitingList = new WaitingList();

    public ClinicLocations locations() { return locations; }
    public MedicalSpecialties specialties() { return specialties; }
    public Patients patients() { return patients; }
    public HealthcareProfessionals professionals() { return professionals; }
    public UserAccounts users() { return users; }
    public ServiceTypes serviceTypes() { return serviceTypes; }
    public Resources resources() { return resources; }
    public TimeSlots timeSlots() { return timeSlots; }
    public Referrals referrals() { return referrals; }
    public Appointments appointments() { return appointments; }
    public ActivityLog activityLog() { return activityLog; }
    public WaitingList waitingList() { return waitingList; }
}
