package ats.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

// appointement for the domian model. represent a bookin from request to confirm
public class Appointment extends DomainObject {
    
private String appointmentNumber;
private LocalDate date;
private LocalTime startTime;
private LocalTime endTime;
private AppointmentStatus status;
private String preferredTimeFrame;

private final Patient patient;                  
private final UserAccount bookedBy;   
private ServiceType serviceType;            
private TimeSlot timeSlot;                     
private HealthcareProfessional professional;    
private Referral referral;                      
private final List<Resource> resources = new ArrayList<>();
// Iteration III (Phase 3a): Register Patient Arrival, UC2 and the additional notes (D-04, D-07)
private LocalDateTime arrivalTime;
private String additionalNotes;
private Consultation consultation;          // Conducted-during, 0..1
private Consultation followUpOf;            // Requests-follow-up, 0..1 (CO12)
// Task 11 (Request Appointment): true while a STORED request holds its slot in the database (the slot
// was reserved when the request was submitted, or the request was loaded with its slot). A slot chosen
// in memory during a session (UC1, or staff choosing a slot for a follow-up) is not a reservation.
private boolean slotReserved;



// start a neew booking requst
public Appointment(Patient patient, UserAccount bookedBy) {
this.patient = patient;
this.bookedBy = bookedBy;
this.status = AppointmentStatus.REQUESTED;
}

// reconstitution of a stored appointment: no slot hold, no resource allocation, no referral or
// waiting list change and no new number. The loader rebuilds the derived links (occupied slot,
// allocated resources, referral appointments) afterwards.
public static Appointment restore(String appointmentNumber, AppointmentStatus status, Patient patient,
UserAccount bookedBy, ServiceType serviceType, HealthcareProfessional professional, TimeSlot timeSlot,
Referral referral, LocalDate date, LocalTime startTime, LocalTime endTime, String preferredTimeFrame) {
Appointment a = new Appointment(patient, bookedBy);
a.appointmentNumber = appointmentNumber;
a.status = status;
a.serviceType = serviceType;
a.professional = professional;
a.timeSlot = timeSlot;
a.referral = referral;
a.date = date;
a.startTime = startTime;
a.endTime = endTime;
a.preferredTimeFrame = preferredTimeFrame;
// a stored request with a slot holds it in the database (Request Appointment, Task 11)
a.slotReserved = status == AppointmentStatus.REQUESTED && timeSlot != null;
return a;
}


// CO12: a follow-up requested during consultation c. Status Requested, no slot, no professional
// and no number yet: Administrative Staff confirm it later (Confirm Pending Appointment).
public static Appointment followUp(Patient patient, UserAccount requestedBy, ServiceType st,
String preferredTimeFrame, Consultation c) {
Appointment a = new Appointment(patient, requestedBy);
a.serviceType = st;
a.preferredTimeFrame = preferredTimeFrame;
a.followUpOf = c;
return a;
}


// reconstitution of the Iteration III columns (arrival time, additional notes) of a stored row
public void restoreDetails(LocalDateTime arrivalTime, String additionalNotes) {
this.arrivalTime = arrivalTime;
this.additionalNotes = additionalNotes;
}


// reconstitution of the Requests-follow-up link (second loading pass)
public void restoreFollowUpOf(Consultation c) {
if (followUpOf != null && followUpOf != c) {
throw new DomainException("appointment is already a follow-up of another consultation");
}
followUpOf = c;
c.addFollowUp(this);
}


public LocalDateTime getArrivalTime() {
return arrivalTime;
}


public String getAdditionalNotes() {
return additionalNotes;
}


public Consultation getConsultation() {
return consultation;
}


public Consultation getFollowUpOf() {
return followUpOf;
}


// set by ClinicalRecord.add (Conducted-during is 1..1 on the consultation side)
void attachConsultation(Consultation c) {
if (consultation != null && consultation != c) {
throw new DomainException("appointment " + appointmentNumber + " already has a consultation");
}
consultation = c;
}


public boolean isScheduledWith(HealthcareProfessional hp) {
return hp != null && professional == hp;
}


// why the patient's arrival cannot be registered today, or null if it can (Register Patient Arrival)
public String arrivalProblem(LocalDate today) {
if (date == null || !date.equals(today)) {
return "appointment " + label() + " is not scheduled for today (" + today + ")";
}
switch (status) {
case CONFIRMED:
return null;
case ARRIVED:
return "the arrival for appointment " + label() + " is already registered";
default:
return "appointment " + label() + " is " + status + "; only a confirmed appointment can be marked arrived";
}
}


// Register Patient Arrival: Confirmed -> Arrived, with the arrival time
public void arrive(LocalDateTime time) {
String problem = arrivalProblem(time.toLocalDate());
if (problem != null) {
throw new DomainException(problem);
}
status = AppointmentStatus.ARRIVED;
arrivalTime = time;
}


// CO13 (called by Consultation.end): Arrived -> Completed; notes are kept unless new ones are given
void complete(String notes) {
if (status != AppointmentStatus.ARRIVED) {
throw new DomainException("appointment " + label() + " is " + status + ", not ARRIVED");
}
status = AppointmentStatus.COMPLETED;
String n = Consultation.blankToNull(notes);
if (n != null) {
additionalNotes = n;
}
}


private String label() {
return appointmentNumber == null ? "(requested)" : appointmentNumber;
}


public String getAppointmentNumber() { 
return appointmentNumber; 
}


public LocalDate getDate() { 
return date; 
}


public LocalTime getStartTime() { 
return startTime; 
}


// copied from the slot like the start time (D-05, OCL rule 1)
public LocalTime getEndTime() { 
return endTime; 
}


public AppointmentStatus getStatus() { 
return status; 
}


public String getPreferredTimeFrame() { 
return preferredTimeFrame; 
}


public Patient getPatient() { 
return patient; 
}


public UserAccount getBookedBy() { 
return bookedBy; 
}


public ServiceType getServiceType() { 
return serviceType; 
}


public TimeSlot getTimeSlot() { 
return timeSlot; 
}


public HealthcareProfessional getProfessional() { 
return professional; 
}


public Referral getReferral() { 
return referral; 
}


public List<Resource> getResources() { 
return resources; 
}


public void setStatus(AppointmentStatus status) { 
this.status = status; 
}


public void setAppointmentNumber(String n) { 
this.appointmentNumber = n; 
}


public void setServiceType(ServiceType st) { 
this.serviceType = st; 
}


public void setPreferredTimeFrame(LocalDate from, LocalDate to) { 
this.preferredTimeFrame = from + " to " + to; 
}


public void setTimeSlot(TimeSlot ts) { 
this.timeSlot = ts; 
}


public void setProfessional(HealthcareProfessional hp) { 
this.professional = hp; 
}


public void setDate(LocalDate d) { 
this.date = d; 
}


public void setStartTime(LocalTime t) { 
this.startTime = t; 
}


public void setReferral(Referral r) { 
this.referral = r; 
}


public void addResource(Resource r) { 
resources.add(r); 
}


// requested, confirmed or arrived: it still uses its slot and resources
public boolean isActive() {
return status == AppointmentStatus.REQUESTED || status == AppointmentStatus.CONFIRMED || status == AppointmentStatus.ARRIVED;
}



// specify the srvice and prefered time
public void specifyService(ServiceType st, LocalDate from, LocalDate to) {
this.serviceType = st;
this.preferredTimeFrame = from + " to " + to;
}



// check if slot is availble and handle referal before we hold it
public boolean selectSlot(TimeSlot ts) {
    
HealthcareProfessional hp = ts.getProfessional();

if (!hp.provides(serviceType)) {
return false;
}

if (!ts.isBookable(serviceType, this)) {
return false;
}

Referral r = null;

if (serviceType.isRequiresReferral()) {
    
r = patient.findValidReferral(serviceType.getSpecialty(), hp);

if (r == null) {
return false;
}

}


if (timeSlot != null) {
releaseEarlierSelection(ts);
}


ts.setAvailable(false);
ts.setOccupant(this);

this.timeSlot = ts;
this.professional = hp;
this.date = ts.getDate();
this.startTime = ts.getStartTime();
this.endTime = ts.getEndTime();
this.referral = r;

if (r != null) {
r.addAppointment(this);
}

for (ResourceRequirement rr : serviceType.getRequirements()) {
Resource res = rr.getResource();
res.allocate(this);
addResource(res);
}

return true;
}



// the reason why a slot was refused
public String rejectionReason(TimeSlot ts) {
if (!ts.getProfessional().provides(serviceType) || !ts.isBookable(serviceType, this)) {
return "slot no longer available";
}
return "referral required, none found";
}



private void releaseEarlierSelection(TimeSlot newSlot) {
timeSlot.setOccupant(null);
if (timeSlot != newSlot) {
timeSlot.setAvailable(true);
}
if (referral != null) {
referral.removeAppointment(this);
}
for (Resource res : resources) {
res.deallocate(this);
}
clearSelection();
}


public void clearSelection() {
timeSlot = null;
professional = null;
referral = null;
date = null;
startTime = null;
endTime = null;
resources.clear();
}



// confrm the appointement and genrate numbre
public void confirm(String n) {
    
if (timeSlot == null) {
throw new DomainException("select a time slot first");
}

setAppointmentNumber(n);
setStatus(AppointmentStatus.CONFIRMED);

if (referral != null) {
referral.setStatus(ReferralStatus.SCHEDULED);
}

WaitingListEntry w = timeSlot.getOffer();

if (w != null) {
w.accept(this);
}

}



// Confirm Pending Appointment: requested earlier (Request Appointment, or a follow-up from CO12), stored,
// and still waiting for staff: status Requested and no number yet
public boolean isPendingRequest() {
return status == AppointmentStatus.REQUESTED && appointmentNumber == null && !isNew();
}


public void checkPendingRequest() {
if (!isPendingRequest()) {
throw new DomainException("this appointment request is " + status
+ (appointmentNumber == null ? "" : " (" + appointmentNumber + ")") + ", not pending");
}
}


// the preferred time frame "YYYY-MM-DD to YYYY-MM-DD" as {from, to}, or null if it has another form
public LocalDate[] preferredDates() {
if (preferredTimeFrame == null) {
return null;
}
String[] parts = preferredTimeFrame.trim().split("\\s+to\\s+");
try {
if (parts.length == 2) {
LocalDate from = LocalDate.parse(parts[0].trim());
LocalDate to = LocalDate.parse(parts[1].trim());
return from.isAfter(to) ? null : new LocalDate[]{from, to};
}
} catch (java.time.format.DateTimeParseException e) {
// another form: no date range
}
return null;
}


// Confirm Pending Appointment, rejection: Requested -> Cancelled. A slot held by the request is freed;
// the follow-up link (Requests-follow-up) is kept as history.
public void reject() {
checkPendingRequest();
if (hasReservedSlot()) {
releaseReservation();
} else {
releaseSlot();
}
status = AppointmentStatus.CANCELLED;
}


// one line for the list of pending requests (no clinical content)
public String pendingDescription() {
return patient.getPatientId() + " " + patient.getFullName()
+ ", " + (serviceType == null ? "-" : serviceType.getId() + " " + serviceType.getName())
+ ", preferred " + (preferredTimeFrame == null ? "-" : preferredTimeFrame)
+ (followUpOf == null ? "" : ", follow-up of appointment " + followUpOf.getAppointment().getAppointmentNumber()
+ " (" + followUpOf.getAppointment().getProfessional().getFullName() + ", " + followUpOf.getDate() + ")")
+ ", requested by " + bookedBy.getUsername()
+ (hasReservedSlot() ? ", reserved slot " + timeSlot.getId() + " " + date + " " + startTime + "-" + endTime
+ " with " + professional.getFullName() : "");
}


// CO29: Requested, Confirmed or Arrived -> Cancelled. The occupied slot is freed (Occupies broken,
// isAvailable true) and returned, or null if there was none. Everything else is kept as history: the
// number, patient, service, professional, date and times, the referral and the allocated resources
// (a cancelled appointment is no longer counted by the capacity rule because it is not active).
public TimeSlot cancel() {
if (!isActive()) {
throw new DomainException("appointment " + label() + " is " + status + "; only a requested, confirmed or "
+ "arrived appointment can be cancelled");
}
if (consultation != null) {
throw new DomainException("appointment " + label() + " has a consultation; it cannot be cancelled");
}
TimeSlot freed = timeSlot;
if (freed != null) {
if (freed.getOccupant() == this) {
freed.setOccupant(null);
}
freed.setAvailable(true);
timeSlot = null;
}
status = AppointmentStatus.CANCELLED;
return freed;
}


// Reschedule Appointment: a Confirmed appointment moves to ts (same appointment, same number, service
// and referral): the old slot is freed and returned, ts is held, the professional, date and times are
// those of ts, and the resources are allocated again from the service's current requirements.
// The caller has checked that ts is bookable.
public TimeSlot moveTo(TimeSlot ts) {
if (status != AppointmentStatus.CONFIRMED) {
throw new DomainException("appointment " + label() + " is " + status + "; only a confirmed appointment can be rescheduled");
}
TimeSlot old = timeSlot;
if (old != null) {
if (old.getOccupant() == this) {
old.setOccupant(null);
}
old.setAvailable(true);
}
ts.setAvailable(false);
ts.setOccupant(this);
timeSlot = ts;
professional = ts.getProfessional();
date = ts.getDate();
startTime = ts.getStartTime();
endTime = ts.getEndTime();
for (Resource res : resources) {
res.deallocate(this);
}
resources.clear();
for (ResourceRequirement rr : serviceType.getRequirements()) {
rr.getResource().allocate(this);
resources.add(rr.getResource());
}
return old;
}


// free the slot if book is cancelled or rescheduled. Only a slot chosen in memory is released: a slot
// reserved in the database by a stored request (Task 11) is kept, so leaving a screen never frees it.
// It is freed only by reject() after the rejection is stored.
public void releaseSlot() {
    
if (timeSlot != null && !hasReservedSlot()) {
releaseEarlierSelection(null);
}

}


// ---------------- Task 11: Request Appointment ----------------

// a stored request whose slot is reserved in the database (status Requested, no number, slot held)
public boolean hasReservedSlot() {
return slotReserved && status == AppointmentStatus.REQUESTED && appointmentNumber == null && timeSlot != null;
}


// after the request is stored with its slot (submitAppointmentRequest COMMIT): the hold is now persistent
public void markSlotReserved() {
if (status != AppointmentStatus.REQUESTED || appointmentNumber != null || timeSlot == null || isNew()) {
throw new DomainException("only a stored appointment request with a time slot can reserve it");
}
slotReserved = true;
}


// rejection of a request that reserved its slot (after the database change): the slot and the resources
// are freed; professional, date, times and referral stay as history, like the stored row
private void releaseReservation() {
if (timeSlot.getOccupant() == this) {
timeSlot.setOccupant(null);
}
timeSlot.setAvailable(true);
timeSlot = null;
for (Resource res : resources) {
res.deallocate(this);
}
resources.clear();
slotReserved = false;
}



public boolean isConfirmed() {
return appointmentNumber != null;
}



public String details() {
return "Patient: " + patient.getFullName()
+ "\n  Service: " + (serviceType == null ? "-" : serviceType.getName())
+ "\n  Professional: " + (professional == null ? "-" : professional.getProfession() + " " + professional.getFullName())
+ "\n  Location: " + (timeSlot == null ? "-" : timeSlot.getLocation().getName())
+ "\n  Date and time: " + (timeSlot == null ? "-" : date + " " + startTime + "-" + timeSlot.getEndTime())
+ (referral == null ? "" : "\n  Referral: " + referral.getReferralNumber()
+ (referral.getPriority() == null ? "" : ", priority " + referral.getPriority())
+ (referral.getIssuedBy() == null ? "" : ", from " + (referral.getIssuedBy().isExternal() ? "external physician " : "")
+ referral.getIssuedBy().getFullName()))
+ "\n  Status: " + status + (appointmentNumber == null ? "" : "\n  Appointment number: " + appointmentNumber);
}

}