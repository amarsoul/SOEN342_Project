# Design Class Diagram (Iteration III)

`Design-class-diagram.puml` is the design class diagram of the Iteration III Java proof of concept (`PoC/src/ats`). It is one integrated diagram and it is the authoritative version. It was drawn from the code, not from the Iteration II diagram: every class box, attribute, operation and association was checked against the compiled classes (see `DESIGN-VALIDATION.md`).

```
Class-diagram/
├── Design-class-diagram.puml / .png          authoritative integrated diagram (Iteration III)
├── README.md                                 this file
├── DESIGN-VALIDATION.md                      how the diagram was checked against the code
├── Views/
│   ├── DCD-Appointments-Iteration-III        UC1, UC4, UC5, pending, cancel, reschedule, arrival
│   ├── DCD-Clinical-Referrals-Iteration-III  UC2 (no prescriptions), UC3, external referrals
│   ├── DCD-Waitlist-Resources-Iteration-III  waiting list (CO20, CO28-CO34), resources (CO35, CO36)
│   ├── DCD-Persistence-Gateway-Iteration-III layers, Data Mapper persistence, calendar Gateway
│   ├── DCD-Patient-Registration-Iteration-III  Register Patient (Task 10), added in Task 12
│   ├── DCD-Patient-Requests-Iteration-III      Request Appointment and Confirm Pending (Task 11), added in Task 12
│   └── DCD-UC1-view, DCD-UC2-view, DCD-UC3-view   HISTORICAL Iteration II views (not maintained)
└── Iteration-II/                             the Iteration II diagram, README and validation (marked historical)
```

The six `DCD-*-Iteration-III` views are generated from the integrated diagram by a script that copies its class boxes and relationships, so they cannot contradict it. A view shows a class from another view by its name only. In each view, `Console` shows only the operations of that view.

## What the diagram shows

| Package | Classes |
|---|---|
| `ats.ui` | `Menu`: the console menu and the command-line start-up (`--db`, `--today`, `--user`, `--reset`, `--setup-clinic-admin`). |
| `ats.controller` | `Console` (facade controller for every system operation, with the role checks), its records `CalendarExport`, `ExternalReferral`, `FreedSlot`, `ImportReport`, `Preview`, `NewPatient` and `PatientRegistration` (Task 10), and `ReferralView`, `ReferralWarning`, `CsvFile`. |
| `ats.domain` | The domain classes (`Patient`, `HealthcareProfessional`, `AdministrativeStaff`, `UserAccount`, `Appointment`, `TimeSlot`, `Availability`, `ServiceType`, `Referral`, `ClinicalRecord`, `Consultation`, `Diagnosis`, `WaitingListEntry`, `Resource`, `ResourceRequirement`, `ActivityLogEntry`, …), the enumerations, the registries (`Registries` and one registry per kind of object; `Patients.Details` is the validated input of Register Patient) and the value types used by the controller, the calendar export and the mappers (`AvailabilityCriteria`, `SlotPeriod`, `CalendarEvent`, `CalendarExportSelection`, `ReferralType`). |
| `ats.calendar` | The Gateway: interface `CalendarGateway`, its implementation `IcsCalendarGateway`, the serializer `IcsWriter` and `CalendarExportException`. |
| `ats.persistence` | `Database` (connection and transactions), `DataLoader` (loads the registries), `Mappers` (holds the 17 mappers), abstract `Mapper` and its 17 subclasses (`AppointmentMapper` and `PatientMapper` are drawn on their own, the other 15 in one box), `SchemaInstaller`, `Seeder`, `PersistenceException`. |

Not shown as their own box: private helper types (`Console.RowPlan`, `Console.Step`, `Mapper.RowReader`, `Database.Work`/`VoidWork`, `SchemaInstaller.SchemaObject`/`State`/`Result`, `Seeder.Outcome`, `Menu.EndOfInput`, `CalendarExportSelection.Mode`, `Codes`). Trivial getters and setters, constructors, `restore(...)` factories used only by the mappers, and `toString`/`equals`/`hashCode` are omitted.

Excluded by p03.iter3.pdf and therefore absent from the diagram and the code: `Prescription`, `PrescriptionLineItem`, `Medication`, `Medications`, invoices and payments.

## Notation and decisions

- **Associations come from Java fields.** An arrow goes from the class that holds the reference to the referenced class, with the field name as role name. A two-way arrow (`<-->`) means both classes hold a reference (for example `Appointment.timeSlot` and `TimeSlot.occupant`). Dashed arrows are dependencies: a parameter, a local variable or a created object, with no field.
- **Multiplicities** come from the Java field (single reference or collection) and from `schema.sql` (NOT NULL and UNIQUE). Examples: `Appointment 0..1 -- 0..1 TimeSlot` (a slot holds at most one appointment, `appointments.time_slot_id` is UNIQUE, and a cancelled appointment releases its slot); `UserAccount 0..1 --> 1 Person` (one account per person, UNIQUE person columns in `user_accounts`); `Referral --> 1 issuedBy`.
- **Composition** is used only where the part is created by, and cannot exist without, its whole: `ClinicalRecord` and its `Consultation`s, `Consultation` and its `Diagnosis`es, `ServiceType` and its `ResourceRequirement`s, `ActivityLog` and its entries, `Registries` and its registries, `Mappers` and its mappers. The registries aggregate (hollow diamond) the objects they index.
- **Database keys are not business identifiers.** `DomainObject.dbId` is the SQLite surrogate key. The business identifiers are separate attributes: `Patient.patientId`, `HealthcareProfessional.id`, `Appointment.appointmentNumber`, `Referral.referralNumber`, `TimeSlot.id`, `ServiceType.id`, `ClinicalRecord.recordNumber`, `AdministrativeStaff.employeeId`, `UserAccount.username`.
- **Mappers are separate from the domain.** `ats.domain` imports no `java.sql` or persistence type; all SQL is in the mappers. `Console` changes the domain objects and saves them through the mappers inside one `Database` transaction.
- **Gateway direction.** `Console` depends on the `CalendarGateway` interface (field `calendarGateway`); `IcsCalendarGateway` realizes it. `Console` creates the default `IcsCalendarGateway` and accepts another one through `setCalendarGateway`. The gateway depends only on `ats.domain.CalendarEvent`; it does not know `Console` or the database.
- **Role checks** are in `Console`: Clinic Administrator or Administrative Staff (`Role.isAdministrative()`) for booking, availability, accounts, Register Patient, arrival, external referrals, pending appointments, cancel, reschedule, waiting list and the calendar export; a Patient account (for its own patient) or an administrative role for Request Appointment; Clinic Administrator only for `addResource` and `defineResourceRequirement`; a Healthcare Professional for consultations and referrals.

## Register Patient and Request Appointment (Tasks 10 and 11, drawn in Task 12)

- `Console` shows `registerPatient(form : NewPatient) : PatientRegistration` and the Request Appointment operations (`startAppointmentRequest`, `searchAppointmentRequestSlots`, `selectAppointmentRequestSlot`, `submitAppointmentRequest`, `cancelAppointmentRequest`, `addRequestToWaitingList`), plus `cancelPendingSelection` and `cancelReschedule`. Its fields `currentRequest`, `requestProposedSlots` and `requestNoSlots` are session state: nothing of an unsubmitted request is stored.
- `Patient.address`, `Patients.findByInsuranceNumber`, `highestNumber`, `nextPatientId(storedHighest)` and `newPatient(patientId, d)`, the record `Patients.Details`, and `PatientMapper` (`insert`, `exists`, `highestNumber`, `findByInsuranceNumber`).
- `Appointment.slotReserved` with `markSlotReserved`, `hasReservedSlot`, `releaseSlot` and the private `releaseReservation`. `slotReserved` is in memory only: it is not a column and not a separate class. A note on `Appointment` describes the two forms of a pending request: (A) a patient request that holds its slot, date, times and allocations; (B) a follow-up request (CO12) with none of them.
- `AppointmentMapper` shows the methods used by arrival and by pending confirmation: `markArrived`, `isStillPending`, `confirmPending`, `rejectPending(a, expectedSlot)`, `isReservedRequestUnchanged`, `allocatedResourceIds`, `confirmReservedRequest`, `highestNumber`, `isSlotOccupied`.
- No association was added. A PATIENT account refers to its patient through `UserAccount.person`; `Patient` holds no reference to its account (note on `UserAccount`).

## Relation to Iteration II

The Iteration II diagram was a partial design for UC1 to UC3, derived from the 18 interaction diagrams. It is kept in `Iteration-II/` with its README and validation; only its title and a header comment were changed to mark it as historical. The main differences:

- Prescriptions and medications are removed (excluded by p03.iter3.pdf); CO11 is superseded.
- The diagram now covers the whole proof of concept: UC4, UC5, CSV import and export, waiting list, resources, pending confirmation, cancel, reschedule, arrival, external referrals and the iCalendar export.
- Persistence (`ats.persistence`), the calendar Gateway (`ats.calendar`) and the presentation (`ats.ui`) are new packages.
- Identifiers follow the code: for example `TimeSlot.id` and `ServiceType.id` instead of `slotId` and `serviceTypeId`.
- `Consultation.end(end, additionalNotes)` and `Console.endConsultation(additionalNotes)` replace `endConsultation()`.

## Regenerating

```
cd Class-diagram
plantuml -DPLANTUML_LIMIT_SIZE=16384 -tpng Design-class-diagram.puml
cd Views && plantuml -DPLANTUML_LIMIT_SIZE=16384 -tpng DCD-*-Iteration-III.puml
```

The views must be regenerated from the integrated diagram whenever it changes. The generator script (`make_dcd_views.py`, from Task 8, updated in Task 12 for the two new views) is in the Task 12 review package, not in the repository.
