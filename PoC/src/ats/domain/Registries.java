package ats.domain;

import java.util.ArrayList;
import java.util.List;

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
    // stored waiting list entries that currently offer a slot (the rest of the waiting list is Phase 3c)
    private final List<WaitingListEntry> offers = new ArrayList<>();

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
    public List<WaitingListEntry> offers() { return offers; }
}
