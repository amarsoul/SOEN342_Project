package ats.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// this is for helthcare professional of the domain model 
// id is a tech identifer for the poc ,  csv import dont have licence number
public class HealthcareProfessional extends Person {
    
private final String id;

private String licenceNumber;

private final String profession;

private final Set<MedicalSpecialty> specialties = new LinkedHashSet<>(); 
private final Set<ClinicLocation> locations = new LinkedHashSet<>();     

private final List<TimeSlot> timeSlots = new ArrayList<>();              
private final List<Availability> availabilities = new ArrayList<>();     



// construtor for the profesional
public HealthcareProfessional(String id, String firstName, String lastName, String profession) {
this(id, firstName, lastName, null, profession);
}

private HealthcareProfessional(String id, String firstName, String lastName, String phone, String profession) {
super(firstName, lastName, phone);
this.id = id;
this.profession = profession;
}

// reconstitution of a stored professional: keeps its code, consumes no counter.
// specialties, locations, slots and availabilities are added afterwards by the loader
public static HealthcareProfessional restore(String id, String firstName, String lastName, String phone,
String profession, String licenceNumber) {
HealthcareProfessional hp = new HealthcareProfessional(id, firstName, lastName, phone, profession);
hp.licenceNumber = licenceNumber;
return hp;
}



public String getId() { 
return id; 
}


public String getLicenceNumber() { 
return licenceNumber; 
}


public void setLicenceNumber(String licenceNumber) { 
this.licenceNumber = licenceNumber; 
}


public String getProfession() { 
return profession; 
}


public Set<MedicalSpecialty> getSpecialties() { 
return specialties; 
}


public Set<ClinicLocation> getLocations() { 
return locations; 
}


public List<TimeSlot> getTimeSlots() { 
return timeSlots; 
}


public List<Availability> getAvailabilities() { 
return availabilities; 
}



public void addSpecialty(MedicalSpecialty ms) { 
specialties.add(ms); 
}


public void addLocation(ClinicLocation cl) { 
locations.add(cl); 
}


public void addTimeSlot(TimeSlot ts) { 
timeSlots.add(ts); 
}



public boolean practisesAt(ClinicLocation cl) { 
return locations.contains(cl); 
}


public boolean specializesIn(MedicalSpecialty ms) { 
return specialties.contains(ms); 
}


public boolean provides(ServiceType st) { 
return st.getProviders().contains(this); 
}



public MedicalSpecialty getMainSpecialty() {
if (specialties.isEmpty()) {
return null;
}
return specialties.iterator().next();
}



// creator pattern: profsional has its availabilities
public Availability createAvailability() {
return new Availability(this);
}


public void addAvailability(Availability av) { 
availabilities.add(av); 
}



// expert pattern: profsional knows the timeslots they are available 

public List<TimeSlot> getBookableSlots(LocalDate from, LocalDate to, ServiceType st, Appointment booking) {
    
List<TimeSlot> result = new ArrayList<>();

for (TimeSlot ts : timeSlots) {
    
if (!ts.getDate().isBefore(from) && !ts.getDate().isAfter(to) && ts.isBookable(st, booking)) {
result.add(ts);
}

}

return result;
}



// it is true if period overlapp with existing slot at any locaiton
public boolean overlapsExistingSlot(SlotPeriod period) {
    
for (TimeSlot ts : timeSlots) {
    
if (ts.overlaps(period.date(), period.start(), period.end())) {
return true;
}

}

return false;
}



@Override
public String toString() {
String spec = getMainSpecialty() == null ? "" : ", " + getMainSpecialty().getName();
return id + "  " + profession + " " + getFullName() + spec;
}

}