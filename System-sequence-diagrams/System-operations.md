## System Operations

### UC1 Book Appointment
- searchPatients(criteria)
- startNewBooking(patientId)
- specifyService(serviceTypeId, fromDate, toDate)
- selectTimeSlot(slotId)
- confirmAppointment()
- cancelBooking()
- addToWaitingList(reason, priority, professionalId [0..1]) (extension 7a, Iteration II)

### UC2 Record Consultation
- startConsultation(appointmentId)
- recordObservations(observations)
- addDiagnosis(code, description)
- recordRecommendations(treatment, followUp)
- ~~addPrescriptionItem(medicationId, dosage, frequency, duration, quantity)~~ (superseded in Iteration III: prescriptions are excluded by p03.iter3.pdf; kept for traceability)
- requestFollowUp(serviceTypeId, preferredTimeFrame)
- endConsultation(additionalNotes [0..1]) (Iteration III; endConsultation() in Iteration II)

### UC3 Issue Referral
- startReferral(patientId)
- setRequestedSpecialty(specialtyId)
- setRequestedProfessional(professionalId)
- enterReferralDetails(clinicalReason, priority)
- submitReferral()
- cancelReferral()

### UC4 Verify Availability (Iteration II)
- searchAvailability(criteria, fromDate, toDate)

### UC5 Make Availability (Iteration II)
- startAvailability(professionalId)
- specifyAvailability(locationId, fromDate, toDate, repetition, daysOfWeek, dayOfMonth, startTime, endTime, slotDurationMinutes)
- confirmAvailability()
- cancelAvailability()

### Import Availability from CSV (Iteration II)
- importAvailability(filePath)

### Export Availability to CSV (Iteration II)
- exportAvailability(filePath)

### Request Waiting List Placement (Iteration II)
- requestWaitingListPlacement(patientId, professionalId [0..1], specialtyId [0..1], serviceTypeId [0..1], fromDate [0..1], toDate [0..1], reason, priority [0..1])

### Cancel Appointment and Identify Eligible Waitlisted Patients (Iteration II)
- cancelAppointment(appointmentId)

### Offer Appointment by Phone, Remove Patient, Update Priority (Iteration II)
- offerAppointment(entryId, slotId)
- declineOffer(entryId)
- recordOfferNotAnswered(entryId)
- removeFromWaitingList(entryId)
- updateWaitingListPriority(entryId, priority)

### Resources (Iteration II)
- addResource(name, type, quantity, locationId [0..1])
- defineResourceRequirement(serviceTypeId, resourceName, quantityNeeded)
- Not implemented, no contract: updateResource, retireResource (see the inventory below)

### Inventory of every system operation (Iteration III)

Every system operation, its contract in `Operation-contracts.md` and the `ats.controller.Console` method that implements it. CO37 to CO64 were added in Iteration III (Task 12) for the operations of the proof of concept that had no contract. The operations of Iterations I and II keep their numbers.

Helper calls of the menu that change nothing are not system operations and have no contract: `requirePatientRegistrationAccess()`, `requireAppointmentRequestAccess()` and `requestsForOwnPatient()` (role checks before the menu asks for input), and lookups such as `getWaitingList`, `getResources`, `getActiveAppointmentsOf`, `getMyAppointmentsToday`, `getSimilarActiveReferrals` and `findExternalPhysician`.

| Use case | System operation | Contract | Java method (`Console`) | Status |
|---|---|---|---|---|
| UC1 Book Appointment | searchPatients(criteria) | CO1 | `searchPatients(String)` | Implemented |
|  | startNewBooking(patientId) | CO2 | `startNewBooking(String)` | Implemented |
|  | specifyService(serviceTypeId, fromDate, toDate) | CO3 | `specifyService(String, LocalDate, LocalDate)` | Implemented |
|  | selectTimeSlot(slotId) | CO4 | `selectTimeSlot(String)` | Implemented |
|  | confirmAppointment() | CO5 | `confirmAppointment()` | Implemented |
|  | cancelBooking() | CO6 | `cancelBooking()` | Implemented |
|  | addToWaitingList(reason, priority, professionalId [0..1]) | CO20 | `addToWaitingList(String, Priority, String)` | Implemented |
| UC2 Record Consultation | startConsultation(appointmentId) | CO7 | `startConsultation(String)` | Implemented |
|  | recordObservations(observations) | CO8 | `recordObservations(String)` | Implemented |
|  | addDiagnosis(code, description) | CO9 | `addDiagnosis(String, String)` | Implemented |
|  | recordRecommendations(treatment, followUp) | CO10 | `recordRecommendations(String, String)` | Implemented |
|  | addPrescriptionItem(...) | CO11 | none | **Superseded**: prescriptions are excluded by p03.iter3.pdf |
|  | requestFollowUp(serviceTypeId, preferredTimeFrame) | CO12 | `requestFollowUp(String, String)` | Implemented (creates a pending request of form B, no slot) |
|  | endConsultation(additionalNotes [0..1]) | CO13 | `endConsultation(String)` | Implemented |
| UC3 Issue Referral | startReferral(patientId) | CO14 | `startReferral(String)` | Implemented |
|  | setRequestedSpecialty(specialtyId) | CO15 | `setRequestedSpecialty(String)` | Implemented |
|  | setRequestedProfessional(professionalId) | CO16 | `setRequestedProfessional(String)` | Implemented |
|  | enterReferralDetails(clinicalReason, priority) | CO17 | `enterReferralDetails(String, Priority)` | Implemented |
|  | submitReferral() | CO18 | `submitReferral(boolean)` | Implemented (the flag confirms a submission despite a similar active referral) |
|  | cancelReferral() | CO19 | `cancelReferral()` | Implemented |
| UC4 Verify Availability | searchAvailability(criteria, fromDate, toDate) | CO21 | `searchAvailability(AvailabilityCriteria, LocalDate, LocalDate)` | Implemented |
| UC5 Make Availability | startAvailability(professionalId) | CO22 | `startAvailability(String)` | Implemented |
|  | specifyAvailability(...) | CO23 | `specifyAvailability(String, LocalDate, LocalDate, Repetition, Set<DayOfWeek>, Integer, LocalTime, LocalTime, int)` | Implemented |
|  | confirmAvailability() | CO24 | `confirmAvailability()` | Implemented |
|  | cancelAvailability() | CO25 | `cancelAvailability()` | Implemented |
| Import / Export Availability (CSV) | importAvailability(filePath) | CO26 | `importAvailability(String)` | Implemented |
|  | exportAvailability(filePath) | CO27 | `exportAvailability(String)` | Implemented |
| Waiting list | requestWaitingListPlacement(...) | CO28 | `requestWaitingListPlacement(String, String, String, String, LocalDate, LocalDate, String, Priority)` | Implemented |
| Cancel Appointment | cancelAppointment(appointmentId) | CO29 | `cancelAppointment(String)` | Implemented |
| Offer by Phone, Remove, Update Priority | offerAppointment(entryId, slotId) | CO30 | `offerAppointment(long, String)` | Implemented |
|  | declineOffer(entryId) | CO31 | `declineOffer(long)` | Implemented |
|  | recordOfferNotAnswered(entryId) | CO32 | `recordOfferNotAnswered(long)` | Implemented |
|  | removeFromWaitingList(entryId) | CO33 | `removeFromWaitingList(long)` | Implemented |
|  | updateWaitingListPriority(entryId, priority) | CO34 | `updateWaitingListPriority(long, Priority)` | Implemented |
| Resources | addResource(name, type, quantity, locationId [0..1]) | CO35 | `addResource(String, ResourceType, int, String)` | Implemented |
|  | defineResourceRequirement(serviceTypeId, resourceName, quantityNeeded) | CO36 | `defineResourceRequirement(String, String, int)` | Implemented |
|  | updateResource, retireResource | none | none | **Not implemented**: no contract, no Java method, no schema support |
| Register Patient (Task 10) | registerPatient(form) | CO37 | `registerPatient(NewPatient)` | Implemented (menu 19) |
| Request Appointment (Task 11) | startAppointmentRequest(patientId [0..1]) | CO38 | `startAppointmentRequest(String)` | Implemented (menu 20) |
|  | searchAppointmentRequestSlots(serviceTypeId, fromDate, toDate) | CO39 | `searchAppointmentRequestSlots(String, LocalDate, LocalDate)` | Implemented |
|  | selectAppointmentRequestSlot(slotId) | CO40 | `selectAppointmentRequestSlot(String)` | Implemented |
|  | submitAppointmentRequest() | CO41 | `submitAppointmentRequest()` | Implemented |
|  | cancelAppointmentRequest() | CO42 | `cancelAppointmentRequest()` | Implemented |
|  | addRequestToWaitingList(reason, priority [0..1], professionalId [0..1]) | CO43 | `addRequestToWaitingList(String, Priority, String)` | Implemented |
| Confirm Pending Appointment | listPendingAppointments() | CO44 | `listPendingAppointments()` | Implemented (menu 13) |
|  | selectPendingAppointment(position) | CO45 | `selectPendingAppointment(int)` | Implemented |
|  | searchSlotsForPending() | CO46 | `searchSlotsForPending()` | Implemented (form B only) |
|  | selectSlotForPending(slotId) | CO47 | `selectSlotForPending(String)` | Implemented (form B only) |
|  | confirmPendingAppointment() | CO48 | `confirmPendingAppointment()` | Implemented (forms A and B) |
|  | rejectPendingAppointment() | CO49 | `rejectPendingAppointment()` | Implemented |
|  | cancelPendingSelection() | CO50 | `cancelPendingSelection()` | Implemented |
| Register Patient Arrival | findTodaysAppointments(patientId) | CO51 | `findTodaysAppointments(String)` | Implemented (menu 6) |
|  | registerArrival(appointmentNumber) | CO52 | `registerArrival(String)` | Implemented |
| Record External Referral | recordExternalReferral(form) | CO53 | `recordExternalReferral(ExternalReferral)` | Implemented (menu 12) |
| View Patient's Referrals | getReferralsOf(patientId) | CO54 | `getReferralsOf(String)` | Implemented (menu 14) |
| Reschedule Appointment | startReschedule(appointmentNumber) | CO55 | `startReschedule(String)` | Implemented (menu 15) |
|  | searchRescheduleSlots(fromDate, toDate) | CO56 | `searchRescheduleSlots(LocalDate, LocalDate)` | Implemented |
|  | selectRescheduleSlot(slotId) | CO57 | `selectRescheduleSlot(String)` | Implemented |
|  | confirmReschedule() | CO58 | `confirmReschedule()` | Implemented |
|  | cancelReschedule() | CO59 | `cancelReschedule()` | Implemented |
| Export Appointments to iCalendar | calendarFileExists(outputPath [0..1]) | CO60 | `calendarFileExists(String)` | Implemented (menu 18) |
|  | exportCalendar(selection, fromDate [0..1], outputPath [0..1], overwrite) | CO61 | `exportCalendar(CalendarExportSelection, LocalDate, String, boolean)` | Implemented, read-only |
| Demo accounts (not authentication) | switchUser(username) | CO62 | `switchUser(String)` | Implemented (menu 10, `--user`); Log In is **partial**: no password |
|  | createProfessionalAccount(professionalId, username) | CO63 | `createProfessionalAccount(String, String)` | Implemented (menu 7) |
| View Clinical Record | viewConsultation(appointmentNumber) | CO64 | `viewConsultation(String)` | **Partial** (menu 9): one consultation, not the whole record |
| No-show | (none) | none | none | **Not implemented**: the status NO_SHOW exists, no operation sets it |
| View Activity Log | (none) | none | `getStoredActivityLog()` only (no menu option) | **Not implemented** as a use case |
| Manage Healthcare Professionals, Manage Clinic Locations | (none) | none | none | **Not implemented**: data comes from the seed and the CSV import |
