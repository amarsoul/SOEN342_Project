# Contract Traceability (Iteration III)

Every operation contract of `Operation-contracts.md` (CO1 to CO64), with the use case it belongs to, the `ats.controller.Console` method that implements it, its persistent effect, and the JUnit test files that call that method. The table was generated in Task 12 from the contracts file, the compiled `Console` class (`javap`) and the test sources (`PoC/test`), by the script `make_traceability.py` of the Task 12 review package. 355 JUnit tests pass on JDK 17 on commit `d31e5b5` (the documentation changes of Task 12 change no Java code).

**Persistent effect.**
- *Read-only:* nothing is changed.
- *Session state:* only the controller's state for the current user changes; nothing is written to SQLite.
- *Persistent, one transaction:* every database change of the operation is made in one `Database.inTransaction` call (SQLite `BEGIN IMMEDIATE`); on any failure it is rolled back and the registries are reloaded.
- *Persistent (log entry):* the only stored change is an ActivityLogEntry, in its own transaction.

The last column lists test files whose source calls the method. It shows where the operation is exercised; it does not claim that every postcondition of the contract has its own assertion.

| Contract | System operation | Use case | Java method | Persistent effect | Validation (JUnit files that call the method) |
|---|---|---|---|---|---|
| CO1 | searchPatients() | UC1 / Search Patient | `Console.searchPatients` | Persistent (log entry) | ArrivalTest, BookingTest, RegisterPatientTest, RequestAppointmentTest, UserAccessTest |
| CO2 | startNewBooking() | UC1 | `Console.startNewBooking` | Session state | BookingTest, CalendarExportTest, CancelAppointmentTest, ReferralBookingTest, ReferralVisibilityTest, RequestAppointmentTest, ResourceManagementTest, TelephoneOfferTest, UserAccessTest, WaitingListPlacementTest (also via TestApp) |
| CO3 | specifyService() | UC1, UC4 | `Console.specifyService` | Session state | BookingTest, CalendarExportTest, CancelAppointmentTest, ReferralBookingTest, ReferralVisibilityTest, RequestAppointmentTest, ResourceManagementTest, TelephoneOfferTest, UserAccessTest, WaitingListPlacementTest (also via TestApp) |
| CO4 | selectTimeSlot() | UC1 | `Console.selectTimeSlot` | Session state (slot held in memory) | BookingTest, CalendarExportTest, ReferralBookingTest, ReferralVisibilityTest, RequestAppointmentTest, ResourceManagementTest, TelephoneOfferTest, UserAccessTest, WaitingListPlacementTest (also via TestApp) |
| CO5 | confirmAppointment() | UC1 | `Console.confirmAppointment` | Persistent, one transaction | BookingTest, ReferralBookingTest, ReferralVisibilityTest, RequestAppointmentTest, ResourceManagementTest, TelephoneOfferTest, UserAccessTest (also via TestApp) |
| CO6 | cancelBooking() | UC1 | `Console.cancelBooking` | Session state | BookingTest, CalendarExportTest, CancelAppointmentTest, ReferralBookingTest, RequestAppointmentTest, RescheduleTest, TelephoneOfferTest, WaitingListPlacementTest |
| CO20 | addToWaitingList() | UC1 ext. 7a | `Console.addToWaitingList` | Persistent, one transaction | WaitingListPlacementTest |
| CO7 | startConsultation() | UC2 | `Console.startConsultation` | Persistent, one transaction | ArrivalTest, CancelAppointmentTest, ClinicalTransactionTest, ConsultationTest, FollowUpTest, PendingAppointmentTest, RecommendationConcurrencyTest, RequestAppointmentTest, UserAccessTest (also via Agenda) |
| CO8 | recordObservations() | UC2 | `Console.recordObservations` | Persistent, one transaction | ArrivalTest, CancelAppointmentTest, ClinicalTransactionTest, ConsultationTest, FollowUpTest, PendingAppointmentTest, RequestAppointmentTest, UserAccessTest (also via Agenda) |
| CO9 | addDiagnosis() | UC2 | `Console.addDiagnosis` | Persistent, one transaction | ClinicalTransactionTest, ConsultationTest (also via Agenda) |
| CO10 | recordRecommendations() | UC2 | `Console.recordRecommendations` | Persistent, one transaction | ConsultationTest, FollowUpTest, RecommendationConcurrencyTest (also via Agenda) |
| CO11 | addPrescriptionItem | UC2 (superseded) | none (superseded) | none | not implemented on purpose (p03.iter3.pdf) |
| CO12 | requestFollowUp() | UC2, Request Follow-up | `Console.requestFollowUp` | Persistent, one transaction | ClinicalTransactionTest, FollowUpTest, PendingAppointmentTest, RequestAppointmentTest (also via Agenda) |
| CO13 | endConsultation() | UC2 | `Console.endConsultation` | Persistent, one transaction | ArrivalTest, CancelAppointmentTest, ClinicalTransactionTest, ConsultationTest, FollowUpTest, PendingAppointmentTest, RequestAppointmentTest, UserAccessTest (also via Agenda) |
| CO14 | startReferral() | UC3 | `Console.startReferral` | Session state (draft) | IssueReferralTest, ReferralVisibilityTest (also via Desk) |
| CO15 | setRequestedSpecialty() | UC3 | `Console.setRequestedSpecialty` | Session state (draft) | IssueReferralTest, ReferralVisibilityTest (also via Desk) |
| CO16 | setRequestedProfessional() | UC3 | `Console.setRequestedProfessional` | Session state (draft) | IssueReferralTest (also via Desk) |
| CO17 | enterReferralDetails() | UC3 | `Console.enterReferralDetails` | Session state (draft) | IssueReferralTest, ReferralVisibilityTest (also via Desk) |
| CO18 | submitReferral() | UC3 | `Console.submitReferral` | Persistent, one transaction | IssueReferralTest, ReferralVisibilityTest (also via Desk) |
| CO19 | cancelReferral() | UC3 | `Console.cancelReferral` | Session state | IssueReferralTest |
| CO21 | searchAvailability() | UC4 | `Console.searchAvailability` | Read-only | RequestAppointmentTest, ResourceManagementTest, RestartTest, TelephoneOfferTest |
| CO22 | startAvailability() | UC5 | `Console.startAvailability` | Session state | AvailabilityTest, PendingAppointmentTest, ReferralBookingTest, RequestAppointmentTest, UserAccessTest (also via Agenda, Clinic, TestApp, Ward) |
| CO23 | specifyAvailability() | UC5 | `Console.specifyAvailability` | Session state | AvailabilityTest, PendingAppointmentTest, ReferralBookingTest, RequestAppointmentTest (also via Agenda, Clinic, TestApp, Ward) |
| CO24 | confirmAvailability() | UC5 | `Console.confirmAvailability` | Persistent, one transaction | AvailabilityTest, PendingAppointmentTest, ReferralBookingTest, RequestAppointmentTest (also via Agenda, Clinic, TestApp, Ward) |
| CO25 | cancelAvailability() | UC5 | `Console.cancelAvailability` | Session state | AvailabilityTest |
| CO26 | importAvailability() | Import Availability from CSV | `Console.importAvailability` | Persistent, one transaction (a savepoint per row: a rejected row is rolled back alone) | AvailabilityTest, BookingTest, CsvImportExportTest, ExternalReferralTest (also via TestApp, Ward) |
| CO27 | exportAvailability() | Export Availability to CSV | `Console.exportAvailability` | Persistent (log entry); writes a file | ConsultationTest, CsvImportExportTest, UserAccessTest |
| CO28 | requestWaitingListPlacement() | Request Waiting List Placement | `Console.requestWaitingListPlacement` | Persistent, one transaction | WaitingListPlacementTest (also via Ward) |
| CO29 | cancelAppointment() | Cancel Appointment | `Console.cancelAppointment` | Persistent, one transaction | CalendarExportTest, CancelAppointmentTest, FreedSlotOfferTest, RequestAppointmentTest, RescheduleTest, ResourceManagementTest, TelephoneOfferTest (also via Agenda) |
| CO30 | offerAppointment() | Offer Appointment by Phone | `Console.offerAppointment` | Persistent, one transaction | FreedSlotOfferTest, RequestAppointmentTest, RescheduleTest, TelephoneOfferTest |
| CO31 | declineOffer() | Offer Appointment by Phone | `Console.declineOffer` | Persistent, one transaction | FreedSlotOfferTest, TelephoneOfferTest |
| CO32 | recordOfferNotAnswered() | Offer Appointment by Phone | `Console.recordOfferNotAnswered` | Persistent, one transaction | FreedSlotOfferTest, TelephoneOfferTest |
| CO33 | removeFromWaitingList() | Remove Patient from Waiting List | `Console.removeFromWaitingList` | Persistent, one transaction | CancelAppointmentTest, TelephoneOfferTest |
| CO34 | updateWaitingListPriority() | Update Waiting List Priority | `Console.updateWaitingListPriority` | Persistent, one transaction | TelephoneOfferTest, WaitingListPlacementTest |
| CO35 | addResource() | Manage Predefined Resources | `Console.addResource` | Persistent, one transaction | CancelAppointmentTest, MapperRoundTripTest, RequestAppointmentTest, RescheduleTest, ResourceManagementTest |
| CO36 | defineResourceRequirement() | Define Service Resource Requirements | `Console.defineResourceRequirement` | Persistent, one transaction | CancelAppointmentTest, RequestAppointmentTest, RescheduleTest, ResourceManagementTest |
| CO37 | registerPatient() | Register Patient | `Console.registerPatient` | Persistent, one transaction | RegisterPatientTest, RequestAppointmentTest |
| CO38 | startAppointmentRequest() | Request Appointment | `Console.startAppointmentRequest` | Session state | RequestAppointmentTest |
| CO39 | searchAppointmentRequestSlots() | Request Appointment | `Console.searchAppointmentRequestSlots` | Session state | RequestAppointmentTest |
| CO40 | selectAppointmentRequestSlot() | Request Appointment | `Console.selectAppointmentRequestSlot` | Session state (slot held in memory) | RequestAppointmentTest |
| CO41 | submitAppointmentRequest() | Request Appointment | `Console.submitAppointmentRequest` | Persistent, one transaction | RequestAppointmentTest |
| CO42 | cancelAppointmentRequest() | Request Appointment | `Console.cancelAppointmentRequest` | Session state | RequestAppointmentTest |
| CO43 | addRequestToWaitingList() | Request Appointment + Waiting List Placement | `Console.addRequestToWaitingList` | Persistent, one transaction | RequestAppointmentTest |
| CO44 | listPendingAppointments() | Confirm Pending Appointment | `Console.listPendingAppointments` | Session state | CalendarExportTest, PendingAppointmentTest, RequestAppointmentTest |
| CO45 | selectPendingAppointment() | Confirm Pending Appointment | `Console.selectPendingAppointment` | Session state | CalendarExportTest, PendingAppointmentTest, RequestAppointmentTest |
| CO46 | searchSlotsForPending() | Confirm Pending Appointment | `Console.searchSlotsForPending` | Session state | CalendarExportTest, PendingAppointmentTest, RequestAppointmentTest |
| CO47 | selectSlotForPending() | Confirm Pending Appointment | `Console.selectSlotForPending` | Session state (slot held in memory) | CalendarExportTest, PendingAppointmentTest, RequestAppointmentTest |
| CO48 | confirmPendingAppointment() | Confirm Pending Appointment | `Console.confirmPendingAppointment` | Persistent, one transaction | CalendarExportTest, PendingAppointmentTest, RequestAppointmentTest |
| CO49 | rejectPendingAppointment() | Confirm Pending Appointment | `Console.rejectPendingAppointment` | Persistent, one transaction | PendingAppointmentTest, RequestAppointmentTest |
| CO50 | cancelPendingSelection() | Confirm Pending Appointment | `Console.cancelPendingSelection` | Session state | RequestAppointmentTest |
| CO51 | findTodaysAppointments() | Register Patient Arrival | `Console.findTodaysAppointments` | Session state | ArrivalTest, RequestAppointmentTest, UserAccessTest (also via Clinic) |
| CO52 | registerArrival() | Register Patient Arrival | `Console.registerArrival` | Persistent, one transaction | ArrivalTest, RequestAppointmentTest (also via Clinic) |
| CO53 | recordExternalReferral() | Record External Referral | `Console.recordExternalReferral` | Persistent, one transaction | ExternalReferralTest, IssueReferralTest, ReferralBookingTest, ReferralVisibilityTest, RequestAppointmentTest (also via Agenda) |
| CO54 | getReferralsOf() | View Patient's Referrals | `Console.getReferralsOf` | Read-only | ReferralVisibilityTest, RequestAppointmentTest |
| CO55 | startReschedule() | Reschedule Appointment | `Console.startReschedule` | Session state | CalendarExportTest, FreedSlotOfferTest, RequestAppointmentTest, RescheduleTest |
| CO56 | searchRescheduleSlots() | Reschedule Appointment | `Console.searchRescheduleSlots` | Session state | CalendarExportTest, FreedSlotOfferTest, RequestAppointmentTest, RescheduleTest |
| CO57 | selectRescheduleSlot() | Reschedule Appointment | `Console.selectRescheduleSlot` | Session state | CalendarExportTest, FreedSlotOfferTest, RescheduleTest |
| CO58 | confirmReschedule() | Reschedule Appointment | `Console.confirmReschedule` | Persistent, one transaction | CalendarExportTest, FreedSlotOfferTest, RescheduleTest |
| CO59 | cancelReschedule() | Reschedule Appointment | `Console.cancelReschedule` | Session state | RequestAppointmentTest, RescheduleTest |
| CO60 | calendarFileExists() | Export Appointments to iCalendar | `Console.calendarFileExists` | Read-only | CalendarExportTest |
| CO61 | exportCalendar() | Export Appointments to iCalendar | `Console.exportCalendar` | Read-only (read transaction); writes a file | CalendarExportTest, RequestAppointmentTest |
| CO62 | switchUser() | Log In (partial: demo selector) | `Console.switchUser` | Session state | ArrivalTest, CalendarExportTest, CancelAppointmentTest, ClinicalTransactionTest, ConsultationTest, ExternalReferralTest, FollowUpTest, IssueReferralTest, PendingAppointmentTest, RecommendationConcurrencyTest, ReferralBookingTest, ReferralVisibilityTest, RegisterPatientTest, RequestAppointmentTest, RescheduleTest, ResourceManagementTest, TelephoneOfferTest, UserAccessTest, WaitingListPlacementTest (also via Agenda, Clinic, Desk, Ward) |
| CO63 | createProfessionalAccount() | Create Professional User Account | `Console.createProfessionalAccount` | Persistent, one transaction | IssueReferralTest, ReferralVisibilityTest, UserAccessTest (also via Clinic, Desk, Ward) |
| CO64 | viewConsultation() | View Clinical Record (partial) | `Console.viewConsultation` | Persistent (log entry only) | ClinicalTransactionTest, ConsultationTest, UserAccessTest |

## Gaps and notes

- **CO11 addPrescriptionItem** is superseded: prescriptions are excluded by p03.iter3.pdf, so there is no Java method on purpose.
- **updateResource and retireResource** (Manage Predefined Resources) have neither a contract nor a Java method, and the schema has no column for a retired resource. They are listed as not implemented in `System-operations.md`.
- **No-show, View Activity Log, Manage Healthcare Professionals, Manage Clinic Locations** have no system operation (not implemented).
- **SSDs.** The operations of CO37 to CO50 have the SSDs `SSD-Register-Patient-Iteration-III`, `SSD-Request-Appointment-Iteration-III` and `SSD-Confirm-Pending-Iteration-III`; CO60 and CO61 have `SSD-ExportCalendar-Iteration-III`. CO51 to CO59 and CO62 to CO64 have a contract but no SSD of their own.
- **Interaction diagrams.** Iteration III designs exist for CO13, CO37, CO41 and CO48 (form A). The other Iteration III operations are designed only in the design class diagram and described in their contracts.
- **A stored patient request** (CO41) has no appointment number, so it cannot be cancelled with CO29; staff reject it with CO49.
- **CO50 cancelPendingSelection** is called directly only by `RequestAppointmentTest`; CO44, CO45 and CO62 also call it inside `Console`, so it runs in every test of those operations.
