## Operation contracts

In the contracts, *u* is the currently selected demo UserAccount (`Console.currentUser`), chosen when the program starts (`--user`) or with switchUser (CO62, menu option 10). The role of *u* controls which operations are allowed. The proof of concept has no password: selecting an account is not authentication, and anyone who runs the program can select any account. Where a contract below says "u is authenticated as X" (CO1 to CO36, written in Iterations I and II), read "the current account u has role X". Postconditions are stated in terms of the domain model and are of three kinds: instance creation or deletion, attribute modification, and association formed or broken.

When a precondition does not hold, the operation reports an error and changes nothing, except where a note says otherwise. Contracts are numbered in the order of the system operations and listed under the use case they belong to. (G) Holding a time slot as soon as it is selected, and removing an unconfirmed booking or a draft referral when a workflow is cancelled (CO6, CO19), are group modeling decisions that make "the slot remains available" and "no appointment/referral is saved" hold in the domain state; the assignment does not prescribe them.

### UC1 Book Appointment

**Contract CO1: searchPatients**
- **Operation:** searchPatients(criteria: SearchCriteria)
- **Cross References:** Use Case: Book Appointment (step 2, extension 3a), Search Patient
- **Preconditions:** u is authenticated with a role allowed to search patients (AdministrativeStaff or HealthcareProfessional).
- **Postconditions:**
  - An ActivityLogEntry instance *log* was created. (instance creation)
  - log.timestamp was set to the current date and time, log.action to "search patients" and log.recordType to "Patient". (attribute modification)
  - log was associated with u. (association formed)
  - (No domain object is otherwise changed; the matching Patients, found by insurance number, date of birth, phone number or partial name, are returned. If none match, the system indicates that no patient was found.)

**Contract CO2: startNewBooking**
- **Operation:** startNewBooking(patientId: PatientID)
- **Cross References:** Use Case: Book Appointment (step 4)
- **Preconditions:** u is authenticated as AdministrativeStaff. A Patient with patientId exists.
- **Postconditions:**
  - An Appointment instance *a* was created. (instance creation)
  - a.status was set to Requested. (attribute modification)
  - a was associated with the Patient whose patientId matches patientId (Booked-for). (association formed)
  - a was associated with u (Booked-by). (association formed)
- **Note:** a has no TimeSlot, HealthcareProfessional or ServiceType yet; these are associated by the following operations. If the booking is abandoned, cancelBooking() (CO6) deletes a.

**Contract CO3: specifyService**
- **Operation:** specifyService(serviceTypeId: String, fromDate: Date, toDate: Date)
- **Cross References:** Use Case: Book Appointment (steps 6-7, extension 7a), Verify Availability
- **Preconditions:** A booking is underway (an Appointment *a* with status Requested exists for this session). A ServiceType matching serviceTypeId exists. fromDate ≤ toDate.
- **Postconditions:**
  - a.preferredTimeFrame was set to fromDate–toDate. (attribute modification)
  - a was associated with the ServiceType matching serviceTypeId (Is-for). (association formed)
  - (The TimeSlots between fromDate and toDate that are *bookable* for the ServiceType, for the Patient of a and for the booking a, as defined in CO21, belonging to HealthcareProfessionals who Provide the ServiceType, are returned. If there are none, the system indicates that no slots are available.)

**Contract CO4: selectTimeSlot**
- **Operation:** selectTimeSlot(slotId: String)
- **Cross References:** Use Case: Book Appointment (steps 8-9, extensions 9a, 9b and 10a)
- **Preconditions:** A booking *a* is underway and associated with a ServiceType *st*. A TimeSlot *ts* matching slotId exists and ts is *bookable* for st, for the Patient of a and for the booking a, as defined in CO21 (it is still available or already held by a, not offered to another patient's waiting list entry, and every Resource st Requires has enough remaining quantity when a's own current allocations are not counted). Let *hp* be the HealthcareProfessional who is Available-during ts; hp Provides st. If st.requiresReferral is true, a valid Referral *r* exists, meaning that:
  - r Concerns the same Patient as a;
  - (G) r.status is Open or Scheduled, i.e. not completed or cancelled (an active referral may result in several appointments);
  - r Requests-specialty the MedicalSpecialty that st Belongs-to, **or** r Requests-professional hp.

  r may have been issued by a clinic HealthcareProfessional (UC3) or by an ExternalPhysician and recorded by staff (Record External Referral); (G) a referral recorded by staff is saved with status Open.
- **Postconditions:**
  - If a was already associated with a TimeSlot *ts'*, a HealthcareProfessional, a Referral or Resources through an earlier selection (e.g. the patient declined the proposed slot, UC1 extension 10a), those Occupies, Scheduled-with, Results-in and Is-allocated associations were broken and, if ts' is not ts, ts'.isAvailable was set to true. (association broken, attribute modification)
  - ts.isAvailable was set to false. (G) (attribute modification)
  - a was associated with ts (Occupies). (association formed)
  - a was associated with hp (Scheduled-with). (association formed)
  - a.date was set to ts.date and a.startTime to ts.startTime. (attribute modification)
  - If st.requiresReferral is true, r was associated with a (Results-in). (association formed)
  - For every Resource *R* that st Requires, a was associated with R (Is-allocated). The quantity allocated is the quantityNeeded of st's ResourceRequirement for R. (association formed)
- **Note:** If ts is no longer available or no longer bookable (UC1 extension 9a), the system reports "slot no longer available"; this includes a required Resource no longer having enough remaining quantity. If st.requiresReferral is true and no valid referral exists, the system reports "referral required" (UC1 extension 9b, failure SSD). In both cases none of the postconditions occur: an earlier selection of a, with its TimeSlot, Referral and Is-allocated associations, stays exactly as it was, and the staff member selects another slot or calls cancelBooking() (CO6). (G) Resources are allocated when the slot is selected, the same moment the slot itself is held, so the capacity check and the allocation happen together and the allocation is released by a new selection or by cancelBooking() (CO6). A ServiceType that Requires no Resource forms no Is-allocated association.

**Contract CO5: confirmAppointment**
- **Operation:** confirmAppointment()
- **Cross References:** Use Case: Book Appointment (steps 10-11)
- **Preconditions:** A booking *a* is underway and is associated with a TimeSlot *ts*, a HealthcareProfessional and a ServiceType (a slot was successfully selected).
- **Postconditions:**
  - a.status was set to Confirmed. (attribute modification)
  - a.appointmentNumber was set to a new unique number. (attribute modification)
  - (G) If a is associated with a Referral *r*, r.status was set to Scheduled. (attribute modification)
  - (G) If ts Is-offered to a WaitingListEntry *w* that Concerns the Patient of a (the patient accepted a phone offer), the Is-offered association between w and ts was broken, w was associated with a (Results-in), and w.status was set to Scheduled. (association broken, association formed, attribute modification)
  - An ActivityLogEntry *log* was created, its timestamp, action ("book appointment") and recordType ("Appointment") were set, and log was associated with u and with the Patient of a. (instance creation, attribute modification, association formed)
- **Note:** ts.isAvailable remains false and the Is-allocated associations remain: both were formed when the slot was selected (CO4). The offer is cleared only on confirmation, so an abandoned booking (CO6) leaves the patient's offer in place.

**Contract CO6: cancelBooking**
- **Operation:** cancelBooking()
- **Cross References:** Use Case: Book Appointment (extensions 7a, 9b, 10a; failure SSD)
- **Preconditions:** A booking *a* is underway and has not been confirmed (a.status is Requested and a.appointmentNumber is not set).
- **Postconditions:**
  - If a is associated with a TimeSlot *ts*, ts.isAvailable was set to true. (attribute modification)
  - All associations of a (Booked-for, Booked-by, Is-for, and, if formed, Occupies, Scheduled-with, Results-in, Is-allocated) were broken. (association broken)
  - a was deleted. (instance deletion)

**Contract CO20: addToWaitingList** (Iteration II)
- **Operation:** addToWaitingList(reason: String, priority: Priority, professionalId: String [0..1])
- **Cross References:** Use Case: Book Appointment (extension 7a), Request Waiting List Placement
- **Preconditions:** u is authenticated as AdministrativeStaff. A booking *a* is underway (a.status is Requested and a.appointmentNumber is not set), a is associated with a ServiceType *st*, and specifyService() found no available TimeSlot. If professionalId is given, a HealthcareProfessional *hp* with licenceNumber = professionalId exists and Provides st.
- **Postconditions:**
  - A WaitingListEntry instance *w* was created. (instance creation)
  - w.dateRequested was set to the current date and time, w.reason to reason, w.priority to priority and w.status to Waiting. (attribute modification)
  - w.fromDate and w.toDate were set to the date range given in specifyService(). (attribute modification)
  - w was associated with the Patient of a (Concerns), with st (Requests-service) and with u (Added-by). (association formed)
  - If st Belongs-to a MedicalSpecialty *ms*, w was associated with ms (Requests-specialty). (association formed)
  - If professionalId was given, w was associated with hp (Requests-professional). (association formed)
  - All associations of a were broken and a was deleted, as in cancelBooking() (CO6). (association broken, instance deletion)
  - An ActivityLogEntry *log* was created with action "add to waiting list" and recordType "WaitingListEntry", and associated with u and with the Patient of w. (instance creation, attribute modification, association formed)
- **Note:** The underway booking held no TimeSlot (none was available), so no slot is released.

### UC2 Record Consultation

**Contract CO7: startConsultation**
- **Operation:** startConsultation(appointmentId: String)
- **Cross References:** Use Case: Record Consultation (steps 1-2, extensions 2a and 2b)
- **Preconditions:** An Appointment *a* with appointmentNumber = appointmentId exists for the current day and a.status is Arrived. u's role grants access to clinical information, and (G) u identifies the HealthcareProfessional with whom a is Scheduled-with. (Authorization is checked first, then arrival.)
- **Postconditions:**
  - A Consultation instance *c* was created. (instance creation)
  - c.date and c.startTime were set to the current date and time. (attribute modification)
  - c was associated with a (Conducted-during). (association formed)
  - c was associated with the ClinicalRecord of a's Patient (Contains). (association formed)
  - An ActivityLogEntry *log* was created with action "open clinical record" and recordType "ClinicalRecord", and associated with u and with a's Patient. (instance creation, attribute modification, association formed)
- **Note:** If u is not authorized (UC2 extension 2a, failure SSD), the system reports "access denied", only an ActivityLogEntry with action "access denied" is created and associated with u and the Patient, no Consultation is created and no clinical information is returned. If u is authorized but a.status is still Confirmed (extension 2b), the system reports that the patient has not arrived and nothing changes.

**Contract CO8: recordObservations**
- **Operation:** recordObservations(observations: String)
- **Cross References:** Use Case: Record Consultation (step 3, optional)
- **Preconditions:** A consultation *c* is underway.
- **Postconditions:**
  - c.observations was set to observations. (attribute modification)

**Contract CO9: addDiagnosis**
- **Operation:** addDiagnosis(code: String, description: String)
- **Cross References:** Use Case: Record Consultation (step 4, repeated zero or more times; see extension 4a)
- **Preconditions:** A consultation *c* is underway.
- **Postconditions:**
  - A Diagnosis instance *d* was created. (instance creation)
  - d.code was set to code and d.description to description. (attribute modification)
  - d was associated with c (Records). (association formed)

**Contract CO10: recordRecommendations**
- **Operation:** recordRecommendations(treatment: String, followUp: String)
- **Cross References:** Use Case: Record Consultation (step 5)
- **Preconditions:** A consultation *c* is underway.
- **Postconditions:**
  - c.treatmentRecommendations was set to treatment. (attribute modification)
  - c.followUpRequirements was set to followUp. (attribute modification)

**Contract CO11: addPrescriptionItem** (SUPERSEDED in Iteration III, kept for traceability)
- **Status (Iteration III):** Superseded. The Iteration III specification removes prescriptions from the scope. This operation and Prescription, PrescriptionLineItem and Medication are not designed, implemented or stored in Iteration III; the contract below is the Iteration II text, unchanged.
- **Operation:** addPrescriptionItem(medicationId: String, dosage: String, frequency: String, duration: String, quantity: Integer)
- **Cross References:** Use Case: Record Consultation (extension 5a), Issue Prescription
- **Preconditions:** A consultation *c* is underway. A Medication with din = medicationId exists.
- **Postconditions:**
  - If c was not yet associated with a Prescription, a Prescription instance was created, its dateIssued was set to the current date, and it was associated with c (Issues). (instance creation, attribute modification, association formed)
  - Let *p* be the Prescription that c Issues (the existing one, or the one just created).
  - A PrescriptionLineItem instance *pli* was created. (instance creation)
  - pli.dosage, pli.frequency, pli.duration and pli.quantity were set to dosage, frequency, duration and quantity. (attribute modification)
  - pli was associated with p (Contains). (association formed)
  - pli was associated with the Medication whose din matches medicationId (Prescribes). (association formed)

**Contract CO12: requestFollowUp**
- **Operation:** requestFollowUp(serviceTypeId: String, preferredTimeFrame: String)
- **Cross References:** Use Case: Record Consultation (extension 5b), Request Follow-up Appointment, Verify Availability
- **Preconditions:** A consultation *c* is underway, Conducted-during Appointment *a*. A ServiceType *st* matching serviceTypeId exists. Availability has been verified: at least one HealthcareProfessional who Provides st has a TimeSlot with isAvailable = true within preferredTimeFrame (otherwise the system reports that no availability exists and nothing changes).
- **Postconditions:**
  - An Appointment instance *fa* was created. (instance creation)
  - fa.status was set to Requested and fa.preferredTimeFrame to preferredTimeFrame. (attribute modification)
  - fa was associated with the Patient of a (Booked-for). (association formed)
  - fa was associated with st (Is-for). (association formed)
  - fa was associated with c (Requests-follow-up). (association formed)
  - fa was associated with u (Booked-by). (association formed)
  - (fa is not associated with any TimeSlot or HealthcareProfessional; it stays pending until Administrative Staff assign a slot and confirm it through Confirm Pending Appointment.)

**Contract CO13: endConsultation**
- **Operation:** endConsultation(additionalNotes: String [0..1])
- **Cross References:** Use Case: Record Consultation (steps 6-7, extension 6a)
- **Iteration III change:** the parameter additionalNotes was added for the "additional notes" that the Iteration III specification asks for when an appointment is closed. In Iteration II the operation was endConsultation(), with no parameter.
- **Preconditions:** A consultation *c* is underway and at least one clinical entry has been recorded in c: c.observations, c.treatmentRecommendations or c.followUpRequirements is set, or at least one Diagnosis is associated with c. No particular category (in particular, no Diagnosis) is required. (G) *This minimum-entry rule is a group modeling assumption, not an assignment requirement.*
- **Postconditions:**
  - c.endTime was set to the current time. (attribute modification)
  - The Appointment *a* that c is Conducted-during had a.status set to Completed. (attribute modification)
  - If additionalNotes is not blank, a.additionalNotes was set to additionalNotes. (attribute modification, Iteration III)
  - An ActivityLogEntry *log* was created with action "record consultation" and recordType "Consultation", and associated with u and with a's Patient. (instance creation, attribute modification, association formed)
- **Note:** If no clinical entry has been recorded (extension 6a), the system indicates that at least one clinical entry is required and nothing changes.

### UC3 Issue Referral

**Contract CO14: startReferral**
- **Operation:** startReferral(patientId: PatientID)
- **Cross References:** Use Case: Issue Referral (steps 1-2)
- **Preconditions:** u identifies an authenticated HealthcareProfessional *hp* who practises at the clinic and is authorized to issue referrals. A Patient with patientId exists.
- **Postconditions:**
  - A Referral instance *r* was created. (instance creation)
  - r.dateIssued was set to the current date and r.status to Draft. (attribute modification)
  - r was associated with the Patient matching patientId (Concerns). (association formed)
  - r was associated with hp (Issued-by). (association formed)
- **Note:** If the referral is abandoned, cancelReferral() (CO19) deletes r.

**Contract CO15: setRequestedSpecialty**
- **Operation:** setRequestedSpecialty(specialtyId: String)
- **Cross References:** Use Case: Issue Referral (steps 3-4, extension 4a)
- **Preconditions:** A referral *r* is underway and r.status is Draft. A MedicalSpecialty *ms* with code = specialtyId exists, and (G) at least one HealthcareProfessional who Specializes-in ms Practises-at a ClinicLocation.
- **Postconditions:**
  - r was associated with ms (Requests-specialty). (association formed)
  - (The HealthcareProfessionals practising ms are returned.)
- **Note:** If no clinic professional practises the specialty (UC3 extension 4a, failure SSD), the system reports "specialty not offered" and r is not associated with ms; the professional then specifies another specialty or calls cancelReferral() (CO19).

**Contract CO16: setRequestedProfessional**
- **Operation:** setRequestedProfessional(professionalId: String)
- **Cross References:** Use Case: Issue Referral (extension 3a)
- **Preconditions:** A referral *r* is underway and r.status is Draft. A HealthcareProfessional *hp* with licenceNumber = professionalId exists (professionalId is the professional's existing licenceNumber). (G) hp Practises-at a ClinicLocation.
- **Postconditions:**
  - r was associated with hp (Requests-professional). (association formed)
- **Note:** CO16 is used instead of setRequestedSpecialty() (CO15) when the referring professional requests a specific professional; the scenario then continues with enterReferralDetails() (CO17). The domain model also allows a referral to request both a specialty and a professional. CO16 has no SSD, since only the main success scenario and the selected failure scenario of each critical use case have SSDs.

**Contract CO17: enterReferralDetails**
- **Operation:** enterReferralDetails(clinicalReason: String, priority: Priority)
- **Cross References:** Use Case: Issue Referral (step 5)
- **Preconditions:** A referral *r* is underway and r.status is Draft.
- **Postconditions:**
  - r.clinicalReason was set to clinicalReason. (attribute modification)
  - r.priority was set to priority. (attribute modification)

**Contract CO18: submitReferral**
- **Operation:** submitReferral()
- **Cross References:** Use Case: Issue Referral (steps 6-7, extension 6a)
- **Preconditions:** A referral *r* is underway, r.status is Draft, r is associated with a MedicalSpecialty (or a requested HealthcareProfessional), and r.clinicalReason and r.priority are set.
- **Postconditions:**
  - r.status was set to Open. (attribute modification)
  - r.referralNumber was set to a new unique number. (attribute modification)
  - An ActivityLogEntry *log* was created with action "issue referral" and recordType "Referral", and associated with u and with r's Patient. (instance creation, attribute modification, association formed)
- **Note:** If the specialty (or professional), the clinical reason or the priority is missing (extension 6a), the system indicates the missing information and r remains Draft.

**Contract CO19: cancelReferral**
- **Operation:** cancelReferral()
- **Cross References:** Use Case: Issue Referral (extensions 4a, 6b; failure SSD)
- **Preconditions:** A referral *r* is underway and r.status is Draft.
- **Postconditions:**
  - All associations of r (Concerns, Issued-by, and, if formed, Requests-specialty or Requests-professional) were broken. (association broken)
  - r was deleted. (instance deletion)

### UC4 Verify Availability (Iteration II)

**Contract CO21: searchAvailability**
- **Operation:** searchAvailability(criteria: AvailabilityCriteria, fromDate: Date, toDate: Date)
- **Cross References:** Use Case: Verify Availability (steps 1-6, extensions 2a, 3a, 4a, 5a); included by Book Appointment, Request Appointment, Reschedule Appointment, Request Follow-up Appointment
- **Preconditions:** u is authenticated as AdministrativeStaff. criteria gives at least one of a ServiceType, a MedicalSpecialty or a HealthcareProfessional, each of which exists. fromDate ≤ toDate.
- **Postconditions:**
  - None: no domain object is changed. (G) The search is not logged because it touches no patient information.
  - (The *bookable* TimeSlots whose date is between fromDate and toDate are returned, sorted by date and time, for the HealthcareProfessionals who are Available-during them and who Provide the ServiceType, Specialize-in the MedicalSpecialty, or are the given HealthcareProfessional.)
- **Definition (bookable),** used by CO3, CO4 and CO21. A TimeSlot *ts* is bookable for an optional ServiceType *st*, an optional Patient *p* and an optional unfinished booking *a* (an Appointment being booked in UC1; none in UC4 used directly) when:
  1. ts.date is not in the past, and ts.isAvailable is true or ts is the TimeSlot that a already Occupies (a slot held by a booking does not block that same booking);
  2. (G) ts is not Is-offered to a WaitingListEntry, unless that entry Concerns p (a held offer is shown only to the patient it was offered to; a search without a patient, as in UC4 used directly, never shows it);
  3. if st is given, ts lasts at least st.durationMinutes;
  4. if st is given, for every Resource *R* that st Requires with quantityNeeded *q* (ResourceRequirement), q plus, for every Appointment other than a that Is-allocated R, has status Requested, Confirmed or Arrived, and Occupies a TimeSlot overlapping ts, the quantityNeeded of R for that Appointment's ServiceType, does not exceed R.quantity. a's own current allocations are not counted, so a reselection never counts the same booking twice.
- **Note:** If no HealthcareProfessional matches (extension 3a) the system reports "no professional matches the criteria"; if professionals match but no slot is returned (extension 5a) it reports "no slots available". An offered slot keeps isAvailable = true because no Appointment occupies it; rule 2 is what holds it for the offered patient. (G) Rule 4 counts only active Appointments, matching the domain-model rule that a TimeSlot is unavailable only while a Requested, Confirmed or Arrived Appointment occupies it.

### UC5 Make Availability (Iteration II)

**Contract CO22: startAvailability**
- **Operation:** startAvailability(professionalId: String)
- **Cross References:** Use Case: Make Availability (steps 1-3)
- **Preconditions:** u is authenticated as AdministrativeStaff. A HealthcareProfessional *hp* with licenceNumber = professionalId exists and Practises-at at least one ClinicLocation.
- **Postconditions:**
  - An Availability instance *av* was created. (instance creation)
  - av was associated with hp (Has). (association formed)
  - (hp's ClinicLocations and existing Availabilities are returned.)
- **Note:** If the workflow is abandoned, cancelAvailability() (CO25) deletes av. (G) As in UC1, the in-progress Availability forms its associations step by step.

**Contract CO23: specifyAvailability**
- **Operation:** specifyAvailability(locationId: String, fromDate: Date, toDate: Date, repetition: Repetition, daysOfWeek: DayOfWeek [0..7], dayOfMonth: Integer [0..1], startTime: Time, endTime: Time, slotDurationMinutes: Integer)
- **Cross References:** Use Case: Make Availability (steps 4-7, extensions 4a, 5a, 6a, 7a, 7b)
- **Preconditions:** An availability *av* is underway for HealthcareProfessional *hp*. A ClinicLocation *cl* with name = locationId exists and hp Practises-at cl. fromDate ≤ toDate and toDate is not in the past. If repetition is Weekly, daysOfWeek is not empty; if Monthly, 1 ≤ dayOfMonth ≤ 31. slotDurationMinutes > 0, startTime < endTime and (endTime − startTime) is a multiple of slotDurationMinutes. At least one date in the range matches the pattern.
- **Postconditions:**
  - av.fromDate, av.toDate, av.repetition, av.daysOfWeek, av.dayOfMonth, av.startTime, av.endTime and av.slotDurationMinutes were set to the given values. (attribute modification)
  - av was associated with cl (Located-at); any earlier Located-at association of av was broken. (association formed, association broken)
  - (A preview of the slots av would generate is returned: the dates, the times and their number. If some of them overlap TimeSlots that hp is already Available-during, at any location, those overlapping slots are listed (extension 7b).)
- **Note:** No TimeSlot is created yet; slots are created on confirmAvailability() (CO24). If a precondition fails, the system reports the invalid input and av is unchanged.

**Contract CO24: confirmAvailability**
- **Operation:** confirmAvailability()
- **Cross References:** Use Case: Make Availability (steps 8-9, extension 7b)
- **Preconditions:** An availability *av* is underway, specifyAvailability() succeeded, and av is associated with a ClinicLocation *cl*.
- **Postconditions:**
  - For every date d from av.fromDate to av.toDate that matches av.repetition (every day if Daily, a day in av.daysOfWeek if Weekly, av.dayOfMonth if Monthly), and every period of av.slotDurationMinutes from av.startTime to av.endTime that does not overlap a TimeSlot hp is already Available-during: (G)
    - a TimeSlot instance *ts* was created; (instance creation)
    - ts.date, ts.startTime and ts.endTime were set to d and the period, and ts.isAvailable to true; (attribute modification)
    - ts was associated with av (Generates), with hp (Available-during) and with cl (Located-at). (association formed)
  - An ActivityLogEntry *log* was created with action "make availability" and recordType "Availability", and associated with u. (instance creation, attribute modification, association formed)
- **Note:** (G) Overlapping periods are skipped, so confirming after extension 7b saves only the non-overlapping slots.

**Contract CO25: cancelAvailability**
- **Operation:** cancelAvailability()
- **Cross References:** Use Case: Make Availability (extensions 7b, 8a; failure SSD)
- **Preconditions:** An availability *av* is underway and confirmAvailability() has not been called.
- **Postconditions:**
  - All associations of av (Has and, if formed, Located-at) were broken. (association broken)
  - av was deleted. (instance deletion)

### Import Availability from CSV (Iteration II)

**Contract CO26: importAvailability**
- **Operation:** importAvailability(filePath: String)
- **Cross References:** Use Case: Import Availability from CSV
- **Preconditions:** u is authenticated as AdministrativeStaff. The file at filePath exists and can be read, and its header has at least the assignment's columns First Name, Last Name, Title, Specialty, Date, Start and End. (G) Two optional columns are recognized: Location and Status (the Status column is the one written by exportAvailability(), CO27).
- **Postconditions:** For every *accepted* row (see the note for the rejection rules):
  - *Professional.* (G) The HealthcareProfessional *hp* whose firstName and lastName match the row was found; if none exists, hp was created with firstName, lastName and profession (= Title) set. (instance creation, attribute modification)
  - *Specialty.* The MedicalSpecialty *ms* whose name matches Specialty was found; if none exists, ms was created with its name set. In either case, hp was associated with ms (Specializes-in) if not already. (instance creation, attribute modification, association formed)
  - *Location.* If the row has a Location, the ClinicLocation *cl* whose name matches it was found; if none exists, cl was created with its name set and associated with the Clinic (Operates). (G) If the file has no Location column, *cl* is the Clinic's only ClinicLocation. In either case, hp was associated with cl (Practises-at) if not already. (instance creation, attribute modification, association formed)
  - *Slot.* A TimeSlot *ts* was created with date, startTime and endTime from the row and isAvailable = true, and associated with hp (Available-during) and with cl (Located-at). ts has no Availability. (instance creation, attribute modification, association formed)
- Once per import, an ActivityLogEntry was created with action "import availability" and recordType "TimeSlot", and associated with u. (instance creation, attribute modification, association formed)
- **Note:** A row is rejected, changes nothing and is reported with its reason when:
  - it is malformed (missing value, invalid date or time, or Start not before End);
  - it overlaps a TimeSlot hp is already Available-during;
  - (G) the file has no Location column and the Clinic does not have exactly one ClinicLocation (reason "location required");
  - (G) its Status is Booked: the file holds no patient or appointment, so a booked slot cannot be rebuilt; it is reported instead of being imported as an available slot.

  A row with Status Available, or with no Status column, is imported as available. The system returns the number of slots imported and each rejected row with its reason. If the file cannot be read, nothing is imported. Attributes that the CSV does not carry (a professional's licenceNumber, a specialty's code, a location's address and phone) are left unset; they are not invented. (G) A professional is identified by first and last name because the CSV has no licence number.
- **Fresh start (G):** The system starts empty. A file in the assignment's format (no Location column) can be imported only after exactly one ClinicLocation exists, created with the clinic's own name, address and phone through *Manage Clinic Locations* (Iteration I). A file with the Location column needs no setup: each location named in the file is found or created. In both cases nothing is invented: attributes the file does not carry stay unset.

### Export Availability to CSV (Iteration II)

**Contract CO27: exportAvailability**
- **Operation:** exportAvailability(filePath: String)
- **Cross References:** Use Case: Export Availability to CSV
- **Preconditions:** u is authenticated as AdministrativeStaff. filePath can be written.
- **Postconditions:**
  - An ActivityLogEntry was created with action "export availability" and recordType "TimeSlot", and associated with u. (instance creation, attribute modification, association formed)
  - (No other domain object is changed. Every TimeSlot is written to the file with the columns First Name, Last Name, Title, Specialty, Date, Start, End, (G) Location (the name of the ClinicLocation the slot is Located-at) and (G) Status: Available if isAvailable is true, otherwise Booked. Specialty is the name of a MedicalSpecialty the professional Specializes-in. The number of rows written is returned.)
- **Note:** A file written by exportAvailability() can be read by importAvailability() (CO26): its available slots are imported and its booked slots are reported as rejected. (G) Rebuilding bookings from an availability file is not supported, because the file holds no patient or appointment.

### Request Waiting List Placement (Iteration II)

**Contract CO28: requestWaitingListPlacement**
- **Operation:** requestWaitingListPlacement(patientId: PatientID, professionalId: String [0..1], specialtyId: String [0..1], serviceTypeId: String [0..1], fromDate: Date [0..1], toDate: Date [0..1], reason: String, priority: Priority [0..1])
- **Cross References:** Use Case: Request Waiting List Placement (outside a booking; inside UC1 extension 7a the operation is addToWaitingList(), CO20)
- **Preconditions:** u is authenticated as a Patient or as AdministrativeStaff. A Patient *p* with patientId exists; if u is a Patient, u Identifies p (a Patient requests only for themselves). At least one of professionalId, specialtyId or a date range (fromDate and toDate) is given; (G) serviceTypeId may also be given. Each given professional (by licenceNumber), specialty (by code) and service type exists. If a date range is given, fromDate ≤ toDate. If u is AdministrativeStaff, priority is given.
- **Postconditions:**
  - A WaitingListEntry instance *w* was created. (instance creation)
  - w.dateRequested was set to the current date and time, w.reason to reason, w.status to Waiting, and w.fromDate and w.toDate to the given dates, if any. (attribute modification)
  - w.priority was set to priority; (G) if u is a Patient, w.priority was set to Routine. (attribute modification)
  - w was associated with p (Concerns) and with u (Added-by), and, for each one given, with the HealthcareProfessional (Requests-professional), the MedicalSpecialty (Requests-specialty) and the ServiceType (Requests-service). (association formed)
  - An ActivityLogEntry was created with action "add to waiting list" and recordType "WaitingListEntry", and associated with u and p. (instance creation, attribute modification, association formed)

### Cancel Appointment, Identify Eligible Waitlisted Patients (Iteration II)

**Contract CO29: cancelAppointment**
- **Operation:** cancelAppointment(appointmentId: String)
- **Cross References:** Use Cases: Cancel Appointment (Iteration I), Identify Eligible Waitlisted Patients (included)
- **Preconditions:** u is authenticated as AdministrativeStaff. An Appointment *a* with appointmentNumber = appointmentId exists and a.status is Requested, Confirmed or Arrived.
- **Postconditions:**
  - a.status was set to Cancelled. (attribute modification)
  - If a Occupies a TimeSlot *ts*, that Occupies association was broken and ts.isAvailable was set to true. (association broken, attribute modification)
  - An ActivityLogEntry was created with action "cancel appointment" and recordType "Appointment", and associated with u and with a's Patient. (instance creation, attribute modification, association formed)
  - (If a TimeSlot ts was freed, the eligible WaitingListEntries are returned, ordered by priority and (G) then by dateRequested: those with status Waiting whose requested HealthcareProfessional, if any, is the one Available-during ts; whose requested MedicalSpecialty, if any, is one that professional Specializes-in; (G) whose requested ServiceType, if any, is a's ServiceType; and whose date range, if any, contains ts.date.)
- **Note:** The Is-allocated associations of a are kept as a record; a Cancelled Appointment is not counted by the capacity rule (CO21, rule 4). Identify Eligible Waitlisted Patients has no operation of its own: it is the result of cancelAppointment().

### Offer Appointment by Phone, Remove Patient from Waiting List, Update Waiting List Priority (Iteration II)

**Contract CO30: offerAppointment**
- **Operation:** offerAppointment(entryId: String, slotId: String)
- **Cross References:** Use Case: Offer Appointment by Phone
- **Preconditions:** u is authenticated as AdministrativeStaff. A TimeSlot *ts* matching slotId was freed by cancelAppointment() (CO29), ts.isAvailable is true and ts is not Is-offered to any WaitingListEntry. A WaitingListEntry *w* identified by entryId exists with status Waiting, is eligible for ts, and is the **next** entry in the order returned by CO29 (priority Urgent, then High, then Routine; (G) equal priorities by oldest dateRequested): every entry ranked before w in that list is no longer eligible, no longer Waiting, or (G) has already been offered ts in this session and did not answer (CO32).
- **Postconditions:**
  - w.status was set to Offered. (attribute modification)
  - w was associated with ts (Is-offered). (association formed)
- **Note:** The patient accepts by being booked through UC1: confirmAppointment() (CO5) breaks Is-offered, links w to the Appointment (Results-in) and sets w.status to Scheduled. While ts Is-offered to w, it is bookable only for w's Patient (CO21, rule 2).

**Contract CO31: declineOffer**
- **Operation:** declineOffer(entryId: String)
- **Cross References:** Use Case: Offer Appointment by Phone (step 2)
- **Preconditions:** u is authenticated as AdministrativeStaff. A WaitingListEntry *w* identified by entryId exists with status Offered.
- **Postconditions:**
  - The Is-offered association between w and its TimeSlot was broken (the slot is released). (association broken)
  - w.status was set to OfferDeclined. (attribute modification)
- **Note:** Staff may then call removeFromWaitingList() (CO33) and offerAppointment() (CO30) for the next eligible entry.

**Contract CO32: recordOfferNotAnswered**
- **Operation:** recordOfferNotAnswered(entryId: String)
- **Cross References:** Use Case: Offer Appointment by Phone (step 3, (G))
- **Preconditions:** u is authenticated as AdministrativeStaff. A WaitingListEntry *w* identified by entryId exists with status Offered.
- **Postconditions:**
  - The Is-offered association between w and its TimeSlot was broken. (association broken)
  - w.status was set to Waiting. (attribute modification)
  - An ActivityLogEntry was created with action "offer not answered" and recordType "WaitingListEntry", and associated with u and with w's Patient. (instance creation, attribute modification, association formed)

**Contract CO33: removeFromWaitingList**
- **Operation:** removeFromWaitingList(entryId: String)
- **Cross References:** Use Case: Remove Patient from Waiting List
- **Preconditions:** u is authenticated as AdministrativeStaff. A WaitingListEntry *w* identified by entryId exists and w.status is not Scheduled or Removed.
- **Postconditions:**
  - If w Is-offered a TimeSlot, that association was broken. (association broken)
  - w.status was set to Removed. (attribute modification)
  - An ActivityLogEntry was created with action "remove from waiting list" and recordType "WaitingListEntry", and associated with u and with w's Patient. (instance creation, attribute modification, association formed)

**Contract CO34: updateWaitingListPriority**
- **Operation:** updateWaitingListPriority(entryId: String, priority: Priority)
- **Cross References:** Use Case: Update Waiting List Priority
- **Preconditions:** u is authenticated as AdministrativeStaff. A WaitingListEntry *w* identified by entryId exists with status Waiting.
- **Postconditions:**
  - w.priority was set to priority. (attribute modification)
  - An ActivityLogEntry was created with action "update waiting list priority" and recordType "WaitingListEntry", and associated with u and with w's Patient. (instance creation, attribute modification, association formed)

### Manage Predefined Resources, Define Service Resource Requirements (Iteration II)

**Contract CO35: addResource**
- **Operation:** addResource(name: String, type: ResourceType, quantity: Integer, locationId: String [0..1])
- **Cross References:** Use Case: Manage Predefined Resources
- **Preconditions:** u is authenticated with role ClinicAdministrator. No Resource with this name exists. quantity > 0. If locationId is given, a ClinicLocation with name = locationId exists.
- **Postconditions:**
  - A Resource instance *R* was created with name, type and quantity set. (instance creation, attribute modification)
  - If locationId is given, R was associated with that ClinicLocation (Located-at). (association formed)

**Contract CO36: defineResourceRequirement**
- **Operation:** defineResourceRequirement(serviceTypeId: String, resourceName: String, quantityNeeded: Integer)
- **Cross References:** Use Case: Define Service Resource Requirements
- **Preconditions:** u is authenticated with role ClinicAdministrator. A ServiceType *st* matching serviceTypeId and a Resource *R* with name = resourceName exist. 0 < quantityNeeded ≤ R.quantity.
- **Postconditions:**
  - If st did not yet Require R, st was associated with R (Requires) and a ResourceRequirement *rr* was created for that link. (association formed, instance creation)
  - rr.quantityNeeded was set to quantityNeeded. (attribute modification)

### Contracts for the system operations added in Iteration III (CO37 to CO64)

These contracts cover the operations of the Iteration III proof of concept (`ats.controller.Console`) that had no contract before. They were written from the Java code as it is tested (355 JUnit tests), and they use the names of the Iteration III design class diagram (`Class-diagram/Design-class-diagram.puml`). They follow the same template as CO1 to CO36, with four more items:

- **Java method:** the `Console` method that implements the operation.
- **Failure:** what the system does when a precondition or a check inside the transaction fails.
- **Persistence:** one of three kinds.
  - *Read-only:* nothing is changed, in memory or in the database.
  - *Session state:* only the controller's state for the current user changes (for example `currentRequest`). Nothing is written to SQLite, and the state is lost when the program ends, when the user is switched (CO62) or after a failed transaction.
  - *Persistent, one transaction:* all database changes are made in one `Database.inTransaction` call (SQLite `BEGIN IMMEDIATE`). Either all are stored or none is. If any check fails, the transaction is rolled back, `Console.recover` reloads every registry from the database and clears the unfinished workflows of the session, and the error is reported. The in-memory objects are changed only after the COMMIT (unless the contract says otherwise).
- **Rules:** the OCL invariants of `Iteration-III/OCL/AppointmentTrackingSystem.ocl` (R1 to R6) and the schema constraints that the operation must keep.

The traceability matrix of all contracts (use case, Java method, persistent effect, tests) is `Contract-Traceability-Iteration-III.md`.

*u* is the current demo account (see the start of this document). "u has an administrative role" means `u.role().isAdministrative()`: Administrative Staff or Clinic Administrator. Every message quoted below is the text of the `DomainException` that Java raises.

#### Register Patient

**Contract CO37: registerPatient**
- **Operation:** registerPatient(form: NewPatient) : PatientRegistration, where NewPatient = (firstName, lastName, phone [0..1], dateOfBirth, insuranceNumber [0..1], address [0..1], username [0..1])
- **Cross References:** Use Case: Register Patient (also UC1 extension 3a); SSD: `SSD-Register-Patient-Iteration-III`; interaction diagram: `Interaction-diagrams/Iteration-III/Register-Patient-Transaction`; Java: `Console.registerPatient(NewPatient)` (the seven-argument overload builds the same record). The menu calls `Console.requirePatientRegistrationAccess()` first, a check with no other effect.
- **Preconditions:**
  - u has an administrative role.
  - The details are valid (`Patients.Details.of`): a first and a last name of 1 to 50 characters, starting with a letter, made of letters, spaces, `.`, apostrophes or `-`; a date of birth that is not in the future and not more than 130 years ago; a phone, if given, of 7 to 25 characters from `0-9 +().-` with at least 7 digits; an insurance number, if given, of 1 to 30 letters, digits, spaces or `-` starting with a letter or digit (`-` alone means none); an address of at most 200 characters.
  - No Patient has the same insurance number (case and spaces at the ends ignored), in memory and in the database.
  - If a username is given, it matches `[A-Za-z0-9._-]{3,30}` and no UserAccount has it, in memory and in the database.
- **Postconditions:**
  - A Patient instance *p* was created. (instance creation)
  - p.patientId was set to "PT" followed by *n*, where *n* = max(the highest stored patient number, read inside the transaction with `PatientMapper.highestNumber()`, the highest number known in memory) + 1. p.firstName, lastName, phone, dateOfBirth, insuranceNumber and address were set from the form. (attribute modification)
  - A ClinicalRecord instance *cr* was created with recordNumber "CR" followed by the same *n* and dateOpened = today, and associated with p. (instance creation, attribute modification, association formed)
  - An ActivityLogEntry was created with action "register patient" and recordType "Patient", and associated with u and p. (instance creation, attribute modification, association formed)
  - If a username was given: a UserAccount *pa* was created with that username and role PATIENT, and associated with p (pa.person = p). An ActivityLogEntry was created with action "create user account" and recordType "UserAccount", and associated with u and p. (instance creation, attribute modification, association formed)
  - p, cr, the entries and pa (if any) were stored in one transaction (`PatientMapper.insert` stores p and cr; `UserAccountMapper.insert`; `ActivityLogMapper.insert`).
  - (The result gives p.patientId, cr.recordNumber, the username or none, and a summary in which only the last two characters of the insurance number are shown.)
- **Failure:** An invalid detail is refused before the transaction and nothing changes. A duplicate insurance number or username found inside the transaction (another program stored it) rolls the transaction back: no patient, record, account or log entry is stored, and the registries are reloaded.
- **Persistence:** Persistent, one transaction. If the highest stored number was higher than the one known in memory (another program registered patients since start-up), every registry is reloaded after the COMMIT (`reloadAfterCommit`), so the new patients of both programs are known.
- **Rules:** `patients.patient_code`, `patients.insurance_number`, `clinical_records.patient_id` and `user_accounts.username` are UNIQUE; one account per person (CHECK and UNIQUE in `user_accounts`). No OCL rule is about patients.
- **Note:** The patient account is a demo account: it is chosen with `--user` or switchUser (CO62), with no password. Register Patient does not authenticate anyone. Patient holds no reference to its account; the account refers to the Patient (`UserAccount.person`).

#### Request Appointment

A request goes through five operations. CO38 to CO40 and CO42 change only the controller's session state. Only CO41 stores something: the request, with its slot and resource allocations, in one transaction. A request is stored as an Appointment with status Requested and no appointmentNumber, holding its slot (form A of a pending request; form B is the follow-up of CO12, which holds no slot).

**Contract CO38: startAppointmentRequest**
- **Operation:** startAppointmentRequest(patientId: String [0..1]) : String
- **Cross References:** Use Case: Request Appointment (start, before step 1); SSD: `SSD-Request-Appointment-Iteration-III`; Java: `Console.startAppointmentRequest(String)`. The menu calls `requireAppointmentRequestAccess()` (refuses a role that cannot request) and `requestsForOwnPatient()` (true for a Patient account, which is then asked no patient id) first; both change nothing.
- **Preconditions:**
  - If u has role PATIENT: u.person is a registered Patient *p*, and patientId is blank or is p.patientId.
  - Otherwise u has an administrative role, and a Patient *p* with patientId exists.
  - (A Healthcare Professional cannot request appointments.)
- **Postconditions:**
  - An unfinished request of this session, if any, was discarded as in CO42.
  - An Appointment instance *a* was created in memory with status Requested, associated with p (patient) and u (bookedBy). It is not added to the Appointments registry. (instance creation, association formed)
  - Console.currentRequest = a. (session state)
  - (p's summary is returned.)
- **Failure:** "access denied: …" or "no patient with id …"; nothing changes.
- **Persistence:** Session state. Nothing is written to SQLite.

**Contract CO39: searchAppointmentRequestSlots**
- **Operation:** searchAppointmentRequestSlots(serviceTypeId: String, fromDate: Date, toDate: Date) : List<TimeSlot>
- **Cross References:** Use Case: Request Appointment (steps 1 to 3; includes Verify Availability); SSD: `SSD-Request-Appointment-Iteration-III`; Java: `Console.searchAppointmentRequestSlots(String, LocalDate, LocalDate)`.
- **Preconditions:** A request *a* was started (CO38). A ServiceType *st* with serviceTypeId exists. fromDate and toDate are given, fromDate ≤ toDate, and toDate is not before today.
- **Postconditions:**
  - A slot that a held from an earlier selection was released in memory (`a.releaseSlot()`; see CO40). (association broken, attribute modification)
  - a was associated with st, and a.preferredTimeFrame was set to "fromDate to toDate". (association formed, attribute modification; memory only)
  - Console.requestProposedSlots was set to the ids of the returned slots, and requestNoSlots to false. (session state)
  - (The returned TimeSlots are those, from max(fromDate, today) to toDate, of each professional who provides st, that are bookable for st and a (CO21: available, long enough, capacity of each required resource, offer rule), and that are not Is-offered to a WaitingListEntry. If st requires a referral, only the slots of professionals covered by a valid referral of the patient are returned. They are sorted by date, time and slot id.)
- **Failure:**
  - If st requires a referral and no provider is covered by a valid referral: "… requires a referral and patient … has no valid referral for it".
  - If no slot is found otherwise: "no slots available", and Console.requestNoSlots is set to true, so the user may choose CO43. The changes to a listed above (service, time frame, earlier slot released) are kept.
  - Invalid service type or dates: the error is reported; the proposed list of the previous search is cleared and a is not changed.
- **Persistence:** Session state.

**Contract CO40: selectAppointmentRequestSlot**
- **Operation:** selectAppointmentRequestSlot(slotId: String) : String
- **Cross References:** Use Case: Request Appointment (step 4, and step 5 "handles any applicable referral requirement"); SSD: `SSD-Request-Appointment-Iteration-III`; Java: `Console.selectAppointmentRequestSlot(String)`, `Appointment.selectSlot(TimeSlot)`.
- **Preconditions:** A request *a* was started and has a ServiceType (CO39 was called). A TimeSlot *ts* with slotId exists, is in Console.requestProposedSlots, is not Is-offered to a WaitingListEntry, and is still bookable for a (`a.selectSlot(ts)` returns true: the professional provides the service, ts is bookable, and a valid referral exists if the service requires one).
- **Postconditions (in memory only, like CO4):**
  - A slot held earlier by a was released. (association broken)
  - a was associated with ts (timeSlot / occupant), and ts.isAvailable was set to false. (association formed, attribute modification)
  - a was associated with ts's HealthcareProfessional, and a.date, startTime and endTime were set from ts. (association formed, attribute modification)
  - If the service requires a referral, a was associated with the valid Referral *r* found for the professional. r.status is not changed. (association formed)
  - For each ResourceRequirement of the service, a was associated with its Resource (Is-allocated). (association formed)
  - (The details of the request are returned.)
- **Failure:** "slot … is not in the proposed list …", "slot … is offered to a waiting list patient", or the rejection reason ("slot no longer available", "referral required, none found"); a is unchanged.
- **Persistence:** Session state. The hold exists only in this program's memory; another program does not see it. Nothing is stored until CO41.

**Contract CO41: submitAppointmentRequest**
- **Operation:** submitAppointmentRequest() : String
- **Cross References:** Use Case: Request Appointment (step 5: "records the appointment with status Requested"); SSD: `SSD-Request-Appointment-Iteration-III`; interaction diagram: `Interaction-diagrams/Iteration-III/Submit-Appointment-Request`; Java: `Console.submitAppointmentRequest()`.
- **Preconditions:**
  - A request *a* was started and holds a TimeSlot *ts* (CO40).
  - u is still allowed to request for a's patient (checked again as in CO38, because the account may have changed).
  - ts is not Is-offered to a WaitingListEntry.
  - Checked again in the database, inside the transaction: ts still exists; no stored appointment occupies ts; ts is not offered to a waiting-list patient; the service's stored resource requirements are the ones in memory; each required resource still has capacity at ts's time (`AppointmentMapper.quantityInUse(r, ts)` + quantityNeeded ≤ quantity); the referral of a, if any, is still Open or Scheduled in the database.
- **Postconditions:**
  - a was stored as an Appointment with status Requested and **no appointmentNumber** (NULL), with its patient, bookedBy u, service type, professional, time slot ts, date, start and end time, preferred time frame and referral (if any). (instance creation in the database)
  - For each Resource allocated to a, an allocation was stored (`appointment_resources`). (association formed)
  - An ActivityLogEntry was created and stored with action "request appointment" and recordType "Appointment", and associated with u and a's Patient. (instance creation, attribute modification, association formed)
  - After the COMMIT: a.slotReserved was set to true (`markSlotReserved`), a was added to the Appointments registry, Console.currentRequest was set to null and requestProposedSlots was cleared. (attribute modification; session state)
  - ts stays held by a (ts.isAvailable false, ts.occupant = a), now also in the database: `appointments.time_slot_id` refers to ts.
  - (No appointment number is used. The referral, if any, stays Open; it becomes Scheduled only when staff confirm the request, CO48.)
- **Failure:** "select a time slot first", "access denied: …", "slot no longer available …", "the resource requirements of … were changed in another session …", "referral … is no longer valid". If a check inside the transaction fails, the transaction is rolled back: no row, allocation or log entry is stored; the registries are reloaded and the unfinished request is discarded (currentRequest = null), so the user starts again.
- **Persistence:** Persistent, one transaction.
- **Rules:** R1 (the request has a date and times, start before end); R4 (a Requested appointment that holds a slot lies inside that slot); R5 (it reserves the professional's time); R6 (it uses resource capacity, because Requested is an active status). Schema: `appointments.time_slot_id` UNIQUE, the composite foreign key to `time_slots (id, professional_id)`, the CHECK that date and times are all set or all NULL, and the slot triggers.
- **Note:** `slotReserved` exists only in memory. It is not a column: when the data is loaded, `Appointment.restore` sets it for every stored Requested appointment that has a slot.

**Contract CO42: cancelAppointmentRequest**
- **Operation:** cancelAppointmentRequest()
- **Cross References:** Use Case: Request Appointment (abandoned before submission); SSD: `SSD-Request-Appointment-Iteration-III`; Java: `Console.cancelAppointmentRequest()`.
- **Preconditions:** none.
- **Postconditions:**
  - If a request *a* was started and not submitted: a slot it held in memory was released (the selection made in CO40 is undone: ts.isAvailable true, the associations with ts, the professional, the referral and the Resources broken, date and times cleared). (association broken, attribute modification; memory only)
  - Console.currentRequest = null, requestProposedSlots was cleared, requestNoSlots = false. (session state)
- **Failure:** none.
- **Persistence:** Session state. Nothing was stored for an unsubmitted request, so nothing is deleted. This operation never touches a submitted request: a stored request is decided by staff (CO48, CO49).

**Contract CO43: addRequestToWaitingList**
- **Operation:** addRequestToWaitingList(reason: String, priority: Priority [0..1], professionalId: String [0..1]) : WaitingListEntry
- **Cross References:** Use Case: Request Appointment, extended by Request Waiting List Placement (no slot available); SSD: `SSD-Request-Appointment-Iteration-III`; Java: `Console.addRequestToWaitingList(String, Priority, String)`, which calls `requestWaitingListPlacement` (CO28).
- **Preconditions:** A request *a* was started, has a ServiceType *st*, and the last search (CO39) found no slot (Console.requestNoSlots is true). The preconditions of CO28 hold for a's patient, st, its specialty and the preferred dates.
- **Postconditions:**
  - The postconditions of CO28 hold, with patientId = a's patient, specialty = st's specialty, serviceTypeId = st, fromDate and toDate = a's preferred dates, and reason, priority and professionalId as given. (For a Patient account the priority is Routine.)
  - The unfinished request was discarded as in CO42. (session state)
  - (No Appointment is stored.)
- **Failure:** "a waiting list placement is offered only when no slot was found for the requested service and dates", or a CO28 error. If the CO28 transaction fails, nothing is stored.
- **Persistence:** Persistent, one transaction (the waiting-list entry and its log entry, as in CO28).

#### Confirm Pending Appointment (Iterations II and III)

A pending request is an Appointment with status Requested and no appointmentNumber that is stored (`Appointment.isPendingRequest()`). It has one of two forms:
- **Form A, a patient request** (CO41): it holds its slot, professional, date, times and resource allocations. Staff confirm that slot or reject the request; no other slot is searched for it.
- **Form B, a follow-up request** (CO12): it has no slot, professional, date or times. Staff search for and select a slot, then confirm, or reject the request.

**Contract CO44: listPendingAppointments**
- **Operation:** listPendingAppointments() : List<Appointment>
- **Cross References:** Use Case: Confirm Pending Appointment (step 1); SSD: `SSD-Confirm-Pending-Iteration-III`; Java: `Console.listPendingAppointments()`.
- **Preconditions:** u has an administrative role.
- **Postconditions:**
  - A selection of a pending request made earlier in this session was left as in CO50. (session state)
  - Console's pending list was set to the pending requests of both forms, in the order they were stored, except the booking underway in UC1. (session state)
  - (The list is returned; each line shows the patient, service, preferred time frame, the consultation it follows (form B) and, for form A, the reserved slot.)
- **Failure:** "access denied: …".
- **Persistence:** Session state.

**Contract CO45: selectPendingAppointment**
- **Operation:** selectPendingAppointment(position: Integer) : String
- **Cross References:** Use Case: Confirm Pending Appointment (step 2); SSD: `SSD-Confirm-Pending-Iteration-III`; Java: `Console.selectPendingAppointment(int)`.
- **Preconditions:** u has an administrative role. The pending list (CO44) is not empty, 1 ≤ position ≤ its size, and the Appointment *a* at that position is still a pending request in memory.
- **Postconditions:**
  - A previous selection was left as in CO50. (session state)
  - Console.currentPending = a. (session state)
  - (The request's details are returned, with the reserved slot for form A.)
- **Failure:** "list the pending appointment requests first", "choose a request from 1 to …", or "this appointment request is …, not pending".
- **Persistence:** Session state.

**Contract CO46: searchSlotsForPending**
- **Operation:** searchSlotsForPending() : List<TimeSlot>
- **Cross References:** Use Case: Confirm Pending Appointment ("if the request has no time slot yet"; includes Verify Availability); SSD: `SSD-Confirm-Pending-Iteration-III` (form B); Java: `Console.searchSlotsForPending()`.
- **Preconditions:** u has an administrative role. A pending request *a* is selected (CO45) and **does not hold a reserved slot** (form B). a has a preferred time frame "from to to" whose end is not before today.
- **Postconditions:**
  - A slot selected earlier for a on this screen was released in memory. (association broken)
  - Console's proposed slots were set to the ids of the returned slots. (session state)
  - (The TimeSlots bookable for a's service and a, of each professional who provides it, from max(from, today) to to, sorted by date and time, are returned.)
- **Failure:** For form A: "this request already holds slot …; confirm the reserved slot or reject the request". Also "the request has no preferred date range …", "the preferred time frame … is over; reject the request", "no slots available for … from … to …; reject the request or try again later".
- **Persistence:** Session state.

**Contract CO47: selectSlotForPending**
- **Operation:** selectSlotForPending(slotId: String) : String
- **Cross References:** Use Case: Confirm Pending Appointment; SSD: `SSD-Confirm-Pending-Iteration-III` (form B); Java: `Console.selectSlotForPending(String)`, `Appointment.selectSlot(TimeSlot)`.
- **Preconditions:** u has an administrative role. A pending request *a* of form B is selected. A TimeSlot *ts* with slotId exists, was proposed by CO46, lies inside a's preferred time frame, and `a.selectSlot(ts)` succeeds (same rules as CO4).
- **Postconditions (in memory only):** The postconditions of CO40 hold for a and ts: a slot held earlier on this screen is released; a is associated with ts, its professional, the referral required (if any) and the required Resources; ts.isAvailable is false; a.date and times are set from ts.
- **Failure:** "this request already holds slot …" (form A), "no time slot with id …", "slot … is not in the proposed list …", "slot … is outside the preferred time frame …", or the rejection reason; a is unchanged.
- **Persistence:** Session state.

**Contract CO48: confirmPendingAppointment**
- **Operation:** confirmPendingAppointment() : String
- **Cross References:** Use Case: Confirm Pending Appointment ("staff confirm the request and its status becomes Confirmed"; "the system checks again that the slot is still available"); SSD: `SSD-Confirm-Pending-Iteration-III`; interaction diagram: `Interaction-diagrams/Iteration-III/Confirm-Reserved-Request` (form A); Java: `Console.confirmPendingAppointment()`, and for form A the private `Console.confirmReservedRequest(Appointment)`.
- **Preconditions, both forms:** u has an administrative role. A pending request *a* is selected (CO45) and is still a pending request in memory.
- **Preconditions, form A (a holds the reserved TimeSlot *ts*), checked inside the transaction:**
  - The stored row is still this pending request on the same slot: status Requested, no number, the same slot, professional, patient, service, date, times and referral; and no other appointment holds ts (`AppointmentMapper.isReservedRequestUnchanged`). This is an ownership check: the plain "is ts occupied" check would find the request itself.
  - ts still exists and is not offered to a waiting-list patient (in memory or in the database).
  - The stored allocations of a are the Resources a has in memory (`allocatedResourceIds`), and the service's stored requirements are the ones in memory.
  - Each allocated Resource *r* is still within capacity: `quantityInUse(r, ts, a)` (a itself not counted) + the quantity a's service needs ≤ r.quantity.
  - The referral of a, if any, is still Open or Scheduled.
- **Preconditions, form B (no reserved slot):**
  - A slot *ts* was selected for a (CO47), inside the preferred time frame, and ts's professional provides a's service.
  - Inside the transaction: the stored row is still pending (`isStillPending`); ts still exists, is not occupied, is not offered to another patient, its stored offer is the one known in memory; requirements unchanged and capacity available (as in CO41).
- **Postconditions, both forms:**
  - a.appointmentNumber was set to "A" followed by five digits: max(the highest stored number, read inside the transaction with `AppointmentMapper.highestNumber()`, the highest known in memory) + 1. (attribute modification)
  - a.status was set to Confirmed. (attribute modification)
  - If a has a Referral *r*, r.status was set to Scheduled. (attribute modification)
  - An ActivityLogEntry was created and stored with action "confirm pending appointment" and recordType "Appointment", and associated with u and a's Patient. (instance creation, attribute modification, association formed)
  - Console.currentPending = null, and the pending list and proposed slots were cleared. (session state)
- **Postconditions, form A only:**
  - The same stored row was updated (number and status) on the condition that it is still Requested, without a number, on ts and with the same professional (`AppointmentMapper.confirmReservedRequest`). No row is inserted and no allocation is inserted again: the allocations stored by CO41 are kept.
  - a keeps ts, its professional, date, times and Resources. (no change)
- **Postconditions, form B only:**
  - The stored row was updated with the number, status, professional, slot, referral, date and times, on the condition that it is still Requested, without a number and without a slot, and has no allocation; then one allocation per Resource of a was inserted (`AppointmentMapper.confirmPending`). (attribute modification, association formed)
  - If ts was Is-offered to a WaitingListEntry *w* of a's patient, w.status was set to Scheduled and w was associated with a (Results-in), as in CO5. (attribute modification, association formed)
  - The follow-up link (Requests-follow-up) is kept.
- **Failure:** "select a time slot first" (form B), "this appointment request was confirmed, rejected or changed in another session; the data was reloaded", "slot … is no longer available; reject the request", "the resources of this request were changed in another session …", "referral … is no longer valid", "this appointment request was already confirmed or rejected in another session". Any failure inside the transaction rolls it back: no number is used, nothing is stored, and the registries are reloaded. For form A, the slot stays reserved by the stored request.
- **Persistence:** Persistent, one transaction.
- **Rules:** R1, R4, R5, R6 hold after the confirmation (the confirmed appointment is a booked appointment inside its slot, reserving the professional and the resources). Schema: `appointment_number` UNIQUE, `appointments.time_slot_id` UNIQUE, the CHECK that a confirmed appointment has a number and a slot, and the slot triggers.

**Contract CO49: rejectPendingAppointment**
- **Operation:** rejectPendingAppointment() : String
- **Cross References:** Use Case: Confirm Pending Appointment ("or they reject it and its status becomes Cancelled"); SSD: `SSD-Confirm-Pending-Iteration-III`; Java: `Console.rejectPendingAppointment()`, `Appointment.reject()`.
- **Preconditions:** u has an administrative role. A pending request *a* is selected and is still pending in memory. Inside the transaction: the stored row is still Requested, without a number, and holds the expected slot: for form A, the reserved slot *ts*; for form B, no slot (a slot selected on this screen is not stored).
- **Postconditions:**
  - a.status was set to Cancelled; in the database the row's slot was set to NULL and its allocations were deleted (`AppointmentMapper.rejectPending(a, expectedSlot)`). (attribute modification, association broken)
  - Form A: the reserved slot was released (`releaseReservation`): ts.occupant was cleared, ts.isAvailable was set to true, a's associations with ts and its Resources were broken, and a.slotReserved was set to false. a's professional, date, times and referral are kept as history, like the stored row. (association broken, attribute modification)
  - Form B: a slot selected on this screen, if any, was released in memory (as in CO42). The follow-up link is kept.
  - An ActivityLogEntry was created and stored with action "reject pending appointment" and recordType "Appointment", and associated with u and a's Patient. (instance creation, attribute modification, association formed)
  - Console.currentPending = null, and the pending list and proposed slots were cleared. (session state)
  - (The appointment is not deleted. A Referral linked to it keeps its status. The freed slot is not added to the session's freed slots, so no waiting-list offer (CO30) is started from a rejection.)
- **Failure:** "this appointment request was already confirmed or rejected in another session": the transaction is rolled back and the registries are reloaded.
- **Persistence:** Persistent, one transaction.
- **Rules:** Schema CHECK: a cancelled appointment holds no slot. R4 to R6 no longer count a.

**Contract CO50: cancelPendingSelection**
- **Operation:** cancelPendingSelection()
- **Cross References:** Use Case: Confirm Pending Appointment (staff leave without a decision, "0 = back"); SSD: `SSD-Confirm-Pending-Iteration-III`; Java: `Console.cancelPendingSelection()`. CO44, CO45 and switchUser (CO62) also call it.
- **Preconditions:** none.
- **Postconditions:**
  - If the selected request *a* does not hold a reserved slot (form B) and a slot was selected for it on this screen, that slot was released in memory. (association broken, attribute modification)
  - Console.currentPending = null and the proposed slots were cleared. (session state)
  - (A slot reserved by a stored request (form A) is **never** released here; `Appointment.releaseSlot()` also keeps it.)
- **Failure:** none.
- **Persistence:** Session state.

#### Register Patient Arrival

**Contract CO51: findTodaysAppointments**
- **Operation:** findTodaysAppointments(patientId: String) : List<Appointment>
- **Cross References:** Use Case: Register Patient Arrival (after Search Patient, CO1: "the system lists the patient's appointments for that day"); SSD: none; Java: `Console.findTodaysAppointments(String)`.
- **Preconditions:** u has an administrative role. A Patient *p* with patientId exists and has at least one appointment today that is not a pending request.
- **Postconditions:**
  - Console.arrivalPatient = p. (session state)
  - (p's appointments of today are returned, without the pending requests, which have no number and cannot arrive.)
- **Failure:** "no patient with id …" or "… has no appointment today (…)"; arrivalPatient is set to null.
- **Persistence:** Session state.

**Contract CO52: registerArrival**
- **Operation:** registerArrival(appointmentNumber: String) : String
- **Cross References:** Use Case: Register Patient Arrival ("the system sets its status to Arrived, records the arrival time, and logs the activity"); SSD: none; Java: `Console.registerArrival(String)`.
- **Preconditions:** u has an administrative role. A patient *p* was listed by CO51. An Appointment *a* with appointmentNumber exists and is an appointment of p; a.date is today and a.status is Confirmed. Inside the transaction, the stored row is still Confirmed.
- **Postconditions:**
  - a.status was set to Arrived and a.arrivalTime to the current date and time. (attribute modification)
  - An ActivityLogEntry was created with action "register arrival" and recordType "Appointment", and associated with u and p. (instance creation, attribute modification, association formed)
  - Both were stored in one transaction (`AppointmentMapper.markArrived`, guarded on status Confirmed). Console.arrivalPatient = null.
- **Failure:** "search the patient and list today's appointments first", "no appointment …", "appointment … is not an appointment of …", "appointment … is not scheduled for today (…)", "the arrival for appointment … is already registered", "appointment … is …; only a confirmed appointment can be marked arrived", "appointment … is no longer CONFIRMED" (changed by another program: rolled back and reloaded).
- **Persistence:** Persistent, one transaction.
- **Rules:** R5 and R6 still count an Arrived appointment.

#### Record External Referral, View Patient's Referrals

**Contract CO53: recordExternalReferral**
- **Operation:** recordExternalReferral(form: ExternalReferral) : String, where ExternalReferral = (patientId, licenceNumber, physicianFirstName [0..1], physicianLastName [0..1], practiceAddress [0..1], specialty [0..1], professionalId [0..1], clinicalReason, priority, dateIssued)
- **Cross References:** Use Case: Record External Referral; SSD: none; Java: `Console.recordExternalReferral(ExternalReferral)`, `Referral.received(...)`, `Referral.submit(String)`.
- **Preconditions:**
  - u has an administrative role. A Patient *p* with patientId exists.
  - licenceNumber is given and matches `[A-Za-z0-9-]{1,20}`, and it is not the licence of a clinic professional (a clinic professional issues referrals through UC3).
  - If no external physician has this licence, physicianFirstName and physicianLastName are given. If one has it, the names given (if any) are the recorded ones, and the practice address given (if any) is the recorded one.
  - A specialty offered at the clinic, a clinic professional, or both are given.
  - clinicalReason and priority are given (checked by `Referral.enterDetails`). dateIssued is given and is not in the future.
- **Postconditions:**
  - If no external physician had this licence: a HealthcareProfessional *ep* was created as an external physician (external = true) with the licence, the names and the practice address, if given. (instance creation, attribute modification)
  - A Referral *r* was created and associated with p (patient), with the external physician (issuedBy), with u (recordedBy), and with the requested MedicalSpecialty and/or HealthcareProfessional. r.clinicalReason, priority and dateIssued were set. (instance creation, attribute modification, association formed)
  - r.referralNumber was set to "R" followed by max(the highest stored number, read inside the transaction, the highest known in memory) + 1, and r.status to Open. (attribute modification)
  - An ActivityLogEntry was created with action "record external referral" and recordType "Referral", and associated with u and p. (instance creation, attribute modification, association formed)
  - ep (if new), r and the entry were stored in one transaction.
- **Failure:** the reason is reported and nothing is stored (for example "the licence number of the referring physician is required", "licence … belongs to clinic professional …", "the referral must request a specialty or a professional", "the date issued … is in the future").
- **Persistence:** Persistent, one transaction.
- **Rules:** R2 (r identifies a referring professional: the external physician), R3 (r is Open and requests a specialty or a professional). Schema: the referral CHECK that a specialty or a professional is requested; `referral_number` UNIQUE.

**Contract CO54: getReferralsOf**
- **Operation:** getReferralsOf(patientId: String) : List<ReferralView>
- **Cross References:** Use Case: View Patient's Referrals (in the use case diagram; no text in `use-cases.md`); SSD: none; Java: `Console.getReferralsOf(String)`.
- **Preconditions:** u has an administrative role or is a Healthcare Professional. A Patient *p* with patientId exists.
- **Postconditions:** none. (A ReferralView of each of p's referrals is returned: number, request, priority, status, referring professional and appointments. The clinical reason is included only for a clinic professional who issued the referral, is the requested professional, or has an appointment booked with it. Administrative staff never get it.)
- **Failure:** "access denied: …" or "no patient with id …".
- **Persistence:** Read-only. No log entry is created.

#### Reschedule Appointment

**Contract CO55: startReschedule**
- **Operation:** startReschedule(appointmentNumber: String) : String
- **Cross References:** Use Case: Reschedule Appointment ("staff select an existing appointment"); SSD: none; Java: `Console.startReschedule(String)`.
- **Preconditions:** u has an administrative role. An Appointment *a* with appointmentNumber exists and a.status is Confirmed.
- **Postconditions:** An earlier reschedule of this session was left as in CO59; Console.currentReschedule = a. (session state)
- **Failure:** "no appointment with number …" or "appointment … is …; only a confirmed appointment can be rescheduled".
- **Persistence:** Session state.

**Contract CO56: searchRescheduleSlots**
- **Operation:** searchRescheduleSlots(fromDate: Date, toDate: Date) : List<TimeSlot>
- **Cross References:** Use Case: Reschedule Appointment ("specify a new preferred time frame … presents available slots"; includes Verify Availability); Java: `Console.searchRescheduleSlots(LocalDate, LocalDate)`.
- **Preconditions:** An appointment *a* is being rescheduled (CO55). fromDate and toDate are given and fromDate ≤ toDate.
- **Postconditions:** The proposed slots were set to the returned slots and the selected new slot was cleared. (session state) (The returned TimeSlots are bookable for a's service, with a's own resource use not counted (CO21), are not a's current slot, are not Is-offered, and belong to a professional who provides the service and whom a's referral, if any, covers. They are sorted by date and time.)
- **Failure:** "give the from and to dates", "the from date is after the to date", "no slots available for … from … to …".
- **Persistence:** Session state.

**Contract CO57: selectRescheduleSlot**
- **Operation:** selectRescheduleSlot(slotId: String) : String
- **Cross References:** Use Case: Reschedule Appointment ("staff select a new slot"); Java: `Console.selectRescheduleSlot(String)`.
- **Preconditions:** An appointment *a* is being rescheduled. A TimeSlot *ts* with slotId exists, was proposed by CO56, is not a's slot, its professional provides the service, it is not offered and is bookable for a, and a's referral (if any) covers its professional.
- **Postconditions:** Console.rescheduleSlot = ts. (session state) (The old and new slot are returned. Unlike CO4, the new slot is not held in memory before the confirmation.)
- **Failure:** the reason is reported and nothing changes.
- **Persistence:** Session state.

**Contract CO58: confirmReschedule**
- **Operation:** confirmReschedule() : FreedSlot
- **Cross References:** Use Case: Reschedule Appointment ("moves the appointment to it and frees the previous slot"), Identify Eligible Waitlisted Patients (as in CO29); Java: `Console.confirmReschedule()`, `Appointment.moveTo(TimeSlot)`, `AppointmentMapper.reschedule(Appointment, TimeSlot)`.
- **Preconditions:** An appointment *a* is being rescheduled and a new slot *ts* was selected (CO57); the CO57 checks still hold. Inside the transaction: ts exists, is not occupied, has no stored offer; the requirements are unchanged; each required resource has capacity at ts without counting a; a's referral, if any, is still active; the stored row is still Confirmed on the old slot *old*.
- **Postconditions:**
  - a's association with old was broken and old.isAvailable was set to true. (association broken, attribute modification)
  - a was associated with ts (ts.isAvailable false), with ts's HealthcareProfessional, and a.date, startTime and endTime were set from ts. a keeps its appointmentNumber, service and referral. (association formed, attribute modification)
  - a's Is-allocated associations were replaced by one per ResourceRequirement of the service. (association broken, association formed)
  - An ActivityLogEntry was created with action "reschedule appointment" and recordType "Appointment", and associated with u and a's Patient. (instance creation, attribute modification, association formed)
  - The row (same number), the allocations and the entry were stored in one transaction.
  - old is recorded as freed in this session (for CO30), and the reschedule workflow was cleared. (session state)
  - (The freed slot old is returned with the eligible WaitingListEntries, ranked as in CO29.)
- **Failure:** "select the new time slot first", "slot … is no longer available; the appointment was not moved", "referral … is no longer valid; the appointment was not moved", "appointment … was changed in another session …": rolled back and reloaded; a stays on old.
- **Persistence:** Persistent, one transaction.
- **Rules:** R1, R4, R5, R6 for a in its new slot.

**Contract CO59: cancelReschedule**
- **Operation:** cancelReschedule()
- **Cross References:** Use Case: Reschedule Appointment (staff leave without moving the appointment); Java: `Console.cancelReschedule()`.
- **Preconditions:** none.
- **Postconditions:** Console.currentReschedule and rescheduleSlot = null and the proposed slots were cleared. (session state) (Nothing was held, so nothing is released.)
- **Failure:** none.
- **Persistence:** Session state.

#### Export Appointments to iCalendar (Iteration III)

**Contract CO60: calendarFileExists**
- **Operation:** calendarFileExists(outputPath: String [0..1]) : Boolean
- **Cross References:** Use Case: Export Appointments to iCalendar (.ics) ("if the file already exists, staff confirm before it is replaced"); SSD: `SSD-ExportCalendar-Iteration-III`; Java: `Console.calendarFileExists(String)`, `CalendarGateway.exists(Path)`.
- **Preconditions:** u has an administrative role. outputPath is blank (the default file `data/exports/appointments.ics`, `Console.DEFAULT_CALENDAR_FILE`) or a valid file name.
- **Postconditions:** none. (Whether the file exists is returned.)
- **Failure:** "access denied: …" or "invalid file name …".
- **Persistence:** Read-only.

**Contract CO61: exportCalendar**
- **Operation:** exportCalendar(selection: CalendarExportSelection, fromDate: Date [0..1], outputPath: String [0..1], overwrite: Boolean) : CalendarExport
- **Cross References:** Use Case: Export Appointments to iCalendar (.ics); SSD: `SSD-ExportCalendar-Iteration-III`; design: `Iteration-III/iCalendar/Sequence-Export-iCalendar`; Java: `Console.exportCalendar(...)`.
- **Preconditions:** u has an administrative role. selection is given: a clinic HealthcareProfessional that exists in the database and is not external, a Patient that exists in the database, or a referral type (INTERNAL or EXTERNAL). The file may be written, and if it exists, overwrite is true.
- **Postconditions:**
  - An iCalendar file was written by the CalendarGateway with one event per booked appointment of the selection (status Confirmed, Arrived, Completed or No-show, with a number and times) from fromDate on (today if not given). Each event has the summary "Booked appointment", the appointment number, service and professional in its description, and the clinic location. It has no patient name, insurance number, contact information or clinical information.
  - (No domain object is changed and no ActivityLogEntry is created. The number of events, the start date, the selection and the absolute file path are returned.)
- **Failure:** "choose a professional, a patient or a referral type", "no healthcare professional with id …", "… is an external physician …", "no patient with id …", or a gateway error followed by "; no calendar was exported". Nothing is changed in the system.
- **Persistence:** Read-only for the system: the events are read in one read transaction (`Database.inReadTransaction`, `BEGIN DEFERRED`). The only effect is the external file.

#### Accounts (demo account selector, not authentication)

**Contract CO62: switchUser**
- **Operation:** switchUser(newUsername: String) : UserAccount
- **Cross References:** Use Case: Log In (**partial**: the proof of concept has a demo account selector, option 10 and `--user`, with no password); Java: `Console.switchUser(String)`.
- **Preconditions:** A UserAccount *v* with newUsername exists.
- **Postconditions:**
  - The unfinished workflows of the session were cleared: an unconfirmed booking (CO6), an unsubmitted request (CO42), the availability being specified, the arrival patient, the consultation and draft referral in memory, the pending selection (CO50) and list, the reschedule (CO59), and the session's freed slots and unanswered offers. (session state; an underway consultation stays stored and can be resumed)
  - Console.currentUser = v, so *u* is now v. (session state)
- **Failure:** "no user account …"; nothing changes.
- **Persistence:** Session state. No log entry is created.
- **Note:** This is not authentication. It selects which demo account's role applies; anyone running the program can select any account.

**Contract CO63: createProfessionalAccount**
- **Operation:** createProfessionalAccount(professionalId: String, newUsername: String) : UserAccount
- **Cross References:** Use Case: Create Professional User Account (in the use case diagram; no text in `use-cases.md`); Java: `Console.createProfessionalAccount(String, String)`.
- **Preconditions:** u has an administrative role. A clinic HealthcareProfessional *hp* with professionalId (id or licence) exists; it is not an external physician and has no UserAccount yet. newUsername matches `[A-Za-z0-9._-]{3,30}` and no UserAccount has it.
- **Postconditions:**
  - A UserAccount *v* was created with username newUsername and role HEALTHCARE_PROFESSIONAL, and associated with hp (v.person = hp). (instance creation, attribute modification, association formed)
  - An ActivityLogEntry was created with action "create user account" and recordType "UserAccount", and associated with u (no patient). (instance creation, attribute modification, association formed)
  - Both were stored in one transaction.
- **Failure:** "… is an external physician; external physicians do not use the system and get no account", "no professional with id …", "… already has the account …", "a username has 3 to 30 …", "the username … is already used". Nothing is stored.
- **Persistence:** Persistent, one transaction.

#### View Clinical Record (partial)

**Contract CO64: viewConsultation**
- **Operation:** viewConsultation(appointmentNumber: String) : String
- **Cross References:** Use Case: View Clinical Record (**partial**: one consultation of one appointment, not the whole record); Java: `Console.viewConsultation(String)`.
- **Preconditions:** An Appointment *a* with appointmentNumber exists. u has clinical access and is the HealthcareProfessional a is scheduled with. a has a Consultation *c*.
- **Postconditions:**
  - An ActivityLogEntry was created and stored with action "open clinical record" and recordType "ClinicalRecord", and associated with u and a's Patient. (instance creation, attribute modification, association formed)
  - (No other object is changed. The clinical summary of c is returned.)
- **Failure:** If u is not that professional, an ActivityLogEntry with action "access denied" and recordType "ClinicalRecord" is created and stored for u and a's Patient, and "access denied: only the healthcare professional of appointment … can open this clinical information" is reported; nothing about the patient is returned. Also "no appointment …" and "appointment … has no consultation".
- **Persistence:** Persistent: only the log entry, stored in its own transaction. The clinical data is read only.

### Operations identified but not yet specified

- **updateResource / retireResource** (Manage Predefined Resources: "adds, updates or retires"). Not implemented and not given contracts: Resource has no attribute that records a retired resource, and the use case does not say which attributes may be updated. To be settled by the group.
- **Allocate Resources to Appointment** and **Check Resource Availability** have no operations of their own: allocation is part of selectTimeSlot() (CO4), selectAppointmentRequestSlot() (CO40) and selectSlotForPending() (CO47), and the check is rule 4 of the bookable definition (CO21).
- **Accepting an offer** has no operation of its own: the patient is booked through UC1 and confirmAppointment() (CO5) records the acceptance.
- **Not implemented, no operation:** mark an appointment No-show, View Activity Log, Manage Healthcare Professionals, Manage Clinic Locations. A stored appointment request can be rejected by staff (CO49) but has no number, so Cancel Appointment (CO29) does not apply to it.
