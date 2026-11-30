package ats.domain;

import java.util.ArrayList;
import java.util.List;

// this is the registry of the appointments, it creates them and give the numbers
public class Appointments {
    
private final List<Appointment> appointments = new ArrayList<>();

private int counter = 0;



// new requested appointment for p, booked by u
public Appointment makeAppointment(Patient p, UserAccount u) {
Appointment a = new Appointment(p, u);
appointments.add(a);
return a;
}



// add a stored appointment (loaded from the database); no new number is used
public void register(Appointment a) {
appointments.add(a);
counter = Math.max(counter, Codes.number(a.getAppointmentNumber(), "A"));
}



// the number the next confirmed appointment will get, without using it
public String peekNextAppointmentNumber() {
return String.format("A%05d", counter + 1);
}



// get the next unique appointment number
public String nextAppointmentNumber() {
counter++;
return String.format("A%05d", counter);
}



// Confirm Pending Appointment: like nextAppointmentNumber, but never below the highest number already
// stored (read in the same transaction), so another program's appointments are not numbered twice
public String nextAppointmentNumber(int storedHighest) {
counter = Math.max(counter, storedHighest) + 1;
return String.format("A%05d", counter);
}



// Confirm Pending Appointment: appointments requested earlier and still waiting (status Requested, no
// number), oldest first. except is the unfinished UC1 booking of this session, which is not a request.
public List<Appointment> findPending(Appointment except) {
List<Appointment> result = new ArrayList<>();
for (Appointment a : appointments) {
if (a != except && a.isPendingRequest()) {
result.add(a);
}
}
return result;
}



// the appointment with this number, or null (requested follow-ups have no number yet)
public Appointment find(String appointmentNumber) {
if (appointmentNumber == null) {
return null;
}
for (Appointment a : appointments) {
if (appointmentNumber.trim().equalsIgnoreCase(a.getAppointmentNumber())) {
return a;
}
}
return null;
}



// the appointments of p on date, by start time
public List<Appointment> findFor(Patient p, java.time.LocalDate date) {
List<Appointment> result = new ArrayList<>();
for (Appointment a : appointments) {
if (a.getPatient() == p && date.equals(a.getDate())) {
result.add(a);
}
}
result.sort((x, y) -> x.getStartTime().compareTo(y.getStartTime()));
return result;
}



// delete the unfinished booking
public void remove(Appointment a) {
appointments.remove(a);
}



public List<Appointment> getAll() {
return appointments;
}



// return only the confirmed appointments
public List<Appointment> getConfirmed() {
    
List<Appointment> result = new ArrayList<>();

for (Appointment a : appointments) {
if (a.getAppointmentNumber() != null) {
result.add(a);
}
}

return result;
}

}