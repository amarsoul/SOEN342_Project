package ats.domain;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

// this is the registry of the patients, it holds the list and creates the patients
public class Patients {
    
private final List<Patient> patients = new ArrayList<>();
private int counter = 0;



// add a patient that already has its id (loaded from the database); no new id is used
public void register(Patient p) {
if (find(p.getPatientId()) != null) {
throw new DomainException("duplicate patient id " + p.getPatientId());
}
patients.add(p);
counter = Math.max(counter, Codes.number(p.getPatientId(), "PT"));
}



public Patient add(String first, String last, String phone, LocalDate dob, String insuranceNumber) {
    
String ins = insuranceNumber;

if (ins == null || ins.isBlank() || ins.trim().equals("-")) {
ins = null;
} else {
ins = ins.trim();
}

Patient p = new Patient("PT" + (++counter), first.trim(), last.trim(), phone, dob, ins);
patients.add(p);
return p;
}



// ---------------- Task 10: Register Patient ----------------

// the identification and contact details typed by staff, checked and cleaned (names trimmed, blank optional
// fields = null). A health insurance number that is not given stays null: no number is invented.
public record Details(String firstName, String lastName, String phone, LocalDate dateOfBirth,
                     String insuranceNumber, String address) {

    public static Details of(String firstName, String lastName, String phone, LocalDate dateOfBirth,
                             String insuranceNumber, String address) {
        String first = name(firstName, "first name");
        String last = name(lastName, "last name");
        if (dateOfBirth == null) {
            throw new DomainException("the date of birth is required");
        }
        if (dateOfBirth.isAfter(SystemDate.today())) {
            throw new DomainException("the date of birth " + dateOfBirth + " is in the future");
        }
        if (dateOfBirth.isBefore(SystemDate.today().minusYears(130))) {
            throw new DomainException("the date of birth " + dateOfBirth + " is more than 130 years ago");
        }
        String tel = optional(phone);
        if (tel != null && (!tel.matches("[0-9 +().-]{7,25}") || tel.replaceAll("[^0-9]", "").length() < 7)) {
            throw new DomainException("a phone number has at least 7 digits and only digits, spaces, '+', '(', ')', '.' or '-'");
        }
        String ins = optional(insuranceNumber);
        if (ins != null && ins.equals("-")) {
            ins = null;   // same meaning as in add(): no insurance number
        }
        if (ins != null && !ins.matches("[A-Za-z0-9][A-Za-z0-9 -]{0,29}")) {
            throw new DomainException("a health insurance number has 1 to 30 letters, digits, spaces or '-'");
        }
        String addr = optional(address);
        if (addr != null && addr.length() > 200) {
            throw new DomainException("the address has more than 200 characters");
        }
        return new Details(first, last, tel, dateOfBirth, ins, addr);
    }

    private static String name(String value, String what) {
        String v = value == null ? "" : value.trim();
        if (v.isEmpty()) {
            throw new DomainException("the " + what + " is required");
        }
        if (!v.matches("\\p{L}[\\p{L} .'-]{0,49}")) {
            throw new DomainException("the " + what + " has 1 to 50 letters, spaces, '.', apostrophes or '-'");
        }
        return v;
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

// the next patient id: one more than the highest number stored in the database (read by Console inside
// the write transaction) or known here, whichever is higher. A patient saved by another program since
// start-up is so never numbered twice; after a failed transaction the registries are reloaded, so no
// number is lost or reused.
public String nextPatientId(int storedHighest) {
counter = Math.max(counter, storedHighest) + 1;
return "PT" + counter;
}

// the highest patient number known in memory
public int highestNumber() {
return counter;
}

// Register Patient (By Creator): the patient with its clinical record, opened today and numbered like the
// patient (PT7 -> CR7). It is NOT added to the registry: Console registers it once both are saved.
public Patient newPatient(String patientId, Details d) {
if (Codes.number(patientId, "PT") == 0) {
throw new DomainException("invalid patient id " + patientId);
}
if (find(patientId) != null) {
throw new DomainException("duplicate patient id " + patientId);
}
Patient p = new Patient(patientId, d.firstName(), d.lastName(), d.phone(), d.dateOfBirth(), d.insuranceNumber(),
        d.address());
new ClinicalRecord("CR" + Codes.number(patientId, "PT"), p, SystemDate.today());
return p;
}

// the patient with this health insurance number (case and surrounding spaces ignored), or null
public Patient findByInsuranceNumber(String insuranceNumber) {
if (insuranceNumber == null || insuranceNumber.isBlank()) {
return null;
}
for (Patient p : patients) {
if (p.getInsuranceNumber() != null && p.getInsuranceNumber().trim().equalsIgnoreCase(insuranceNumber.trim())) {
return p;
}
}
return null;
}



// find patients that match the criteria
public List<Patient> search(String criteria) {
    
List<Patient> matches = new ArrayList<>();

for (Patient p : patients) {
if (p.matches(criteria)) {
matches.add(p);
}
}

return matches;
}



// find patient with this id, or null
public Patient find(String patientId) {
    
for (Patient p : patients) {
if (p.getPatientId().equalsIgnoreCase(patientId.trim())) {
return p;
}
}

return null;
}



public List<Patient> getAll() { 
return patients; 
}

}