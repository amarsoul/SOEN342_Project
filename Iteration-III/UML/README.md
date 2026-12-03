# Iteration III UML

This folder holds the final Iteration III UML models required by the Iteration III specification, other than the design class diagram (which stays in `Class-diagram/`) and the iCalendar diagrams (in `Iteration-III/iCalendar/`).

## Authoritative diagrams

| Required deliverable | Authoritative file | What it shows | Source of truth |
|---|---|---|---|
| 1. Updated use case diagram | `Use-Case-Diagram-Iteration-III.puml` / `.png` | Every use case in scope for Iteration III, grouped in packages inside the system boundary, with the four actors, include/extend/generalization relationships and extension points. UC1 to UC5 are marked critical. | `use-cases.md` |
| 2. Updated UML class diagram | `Class-diagram/Design-class-diagram.puml` / `.png` | All packages of the Java proof of concept: `ats.ui`, `ats.controller`, `ats.domain`, `ats.calendar`, `ats.persistence`. Details: `Class-diagram/README.md`. | Java code (`PoC/src/ats`) |
| 3. System Data Model in UML | `System-Data-Model-Iteration-III.puml` / `.png` | The 23 SQLite tables as `<<table>>` classes with primary keys, business identifiers, foreign keys, nullability, UNIQUE and CHECK constraints; one association per foreign key (46); notes on the 11 triggers, the 17 named indexes and where each scheduling rule is enforced. | `PoC/resources/schema.sql` |
| 4. iCal export: class view and sequence diagram | `Iteration-III/iCalendar/Class-View-iCalendar.puml`, `Sequence-Export-iCalendar.puml` (+ `.png`) | The Gateway pattern and one export run. Checked against the code: no factual difference found. | Java code |
| 5. OCL constraints | `Iteration-III/OCL/AppointmentTrackingSystem.ocl` | The six business rules as OCL invariants on the design class diagram, with explanation and validation | Design class diagram |

Supplementary views (same content as the authoritative diagrams, split for reading):

- `Views/UC-View-Appointments-WaitingList`, `Views/UC-View-Consultations-Referrals`, `Views/UC-View-Availability-Resources-Admin`: parts of the use case diagram.
- `Class-diagram/Views/DCD-*-Iteration-III`: six views of the design class diagram, generated from it (including Patient Registration and Patient Requests).

Also added in Iteration III, outside this folder:
- SSDs: `System-sequence-diagrams/SSD-UC2-main-Iteration-III` (UC2 without the prescription loop, with `endConsultation(additionalNotes)`), `SSD-ExportCalendar-Iteration-III`, `SSD-Register-Patient-Iteration-III`, `SSD-Request-Appointment-Iteration-III` and `SSD-Confirm-Pending-Iteration-III`.
- Operation contracts CO37 to CO64 for the operations added in Iteration III (`System-sequence-diagrams/Operation-contracts.md`), the inventory of every system operation with its contract and Java method (`System-operations.md`), and the contract traceability matrix (`Contract-Traceability-Iteration-III.md`).
- Interaction diagrams: `Interaction-diagrams/UC2/CO13-endConsultation-Iteration-III`, and `Interaction-diagrams/Iteration-III/Register-Patient-Transaction`, `Submit-Appointment-Request` and `Confirm-Reserved-Request`.

## Use case traceability: specified, implemented, deferred

"Specified" means the use case has text in `use-cases.md`. "Implemented" refers to the Java proof of concept; the number is the console menu option.

| Package | Use case | Specified | Proof of concept |
|---|---|---|---|
| Appointments | UC1 Book Appointment (critical) | Fully dressed | Implemented (5) |
| | Request Appointment | Brief | Implemented (20): a Patient account for its own patient, or Administrative Staff / the Clinic Administrator for a patient. The request reserves a slot and is stored as Requested with no number. Design class diagram, `SSD-Request-Appointment-Iteration-III`, contracts CO38 to CO43. |
| | Confirm Pending Appointment | Brief | Implemented (13), for both kinds of request: a follow-up (CO12, no slot: staff choose one) and a patient request (its reserved slot is confirmed or the request rejected). `SSD-Confirm-Pending-Iteration-III`, contracts CO44 to CO50 |
| | Reschedule Appointment | Brief | Implemented (15) |
| | Cancel Appointment | Brief | Implemented (15) |
| | Register Patient Arrival | Brief | Implemented (6) |
| | Search Patient | Brief | Implemented as an included step (5, 6, 14); no menu option of its own |
| | Verify Referral Requirement | In UC1 | Implemented inside booking (`Appointment.selectSlot`, `Patient.findValidReferral`) |
| | UC4 Verify Availability (critical) | Fully dressed | Implemented (3) |
| | Verify Scheduling Constraints | In UC4 | Implemented (`TimeSlot.isBookable`, schema CHECKs and triggers) |
| | No-show | Status only | `NO_SHOW` exists in the code and the schema, but no operation sets it |
| Waiting List | Request Waiting List Placement | Brief | Implemented (UC1 extension 7a in 5; 16 for staff, and for a patient's own requests) |
| | Identify Eligible Waitlisted Patients | Brief | Implemented (after a cancel or reschedule) |
| | Offer Appointment by Phone | Brief | Implemented (16) |
| | Remove Patient from Waiting List | Brief | Implemented (16) |
| | Update Waiting List Priority | Brief | Implemented (16) |
| Consultations and Referrals | UC2 Record Consultation (critical) | Fully dressed | Implemented (8), without prescriptions, with additional notes |
| | Record Clinical Information | In UC2 | Implemented inside UC2 |
| | Request Follow-up Appointment | Brief | Implemented (8) |
| | View Clinical Record | Brief | **Partial** (9): shows one consultation of an appointment, not the whole record |
| | UC3 Issue Referral (critical) | Fully dressed | Implemented (11) |
| | Record External Referral | Brief | Implemented (12) |
| | View Patient's Referrals | No text (Iteration III addition) | Implemented (14) |
| Availability | Manage Professional Schedule | Brief | Through its three specializations only; no change or deletion of an existing availability |
| | UC5 Make Availability (critical) | Fully dressed | Implemented (4) |
| | Import Availability from CSV | Brief | Implemented (1) |
| | Export Availability to CSV | Brief | Implemented (2) |
| Resources | Manage Predefined Resources | Brief | **Partial** (17): add and view; update and retire are not implemented (no contract, no schema support) |
| | Define Service Resource Requirements | Brief | Implemented (17, Clinic Administrator only) |
| | Allocate Resources to Appointment | Brief | Implemented inside booking (CO4) |
| | Check Resource Availability | Brief | Implemented (`Resource.hasCapacity`, re-checked in the booking transaction) |
| Calendar export | Export Appointments to iCalendar (.ics) | Brief (Iteration III) | Implemented (18) |
| Administration and Access | Register Patient | Brief | Implemented (19): patient id, clinical record and an optional demo patient account in one transaction. Design class diagram, `SSD-Register-Patient-Iteration-III`, contract CO37 |
| | Create Professional User Account | No text (Iteration III addition) | Implemented (7) |
| | Manage Healthcare Professionals | Brief | **Not implemented**: professionals come from the seed data and the CSV import |
| | Manage Clinic Locations | Brief | **Not implemented**: locations come from the seed data and the CSV import |
| | View Activity Log | Brief | **Not implemented** as a menu option: the log is stored (append-only) and read by `Console.getStoredActivityLog()` |
| | Log In | Brief | **Partial**: a demo account selector (`--user`, option 10), no password or authentication |
| Excluded from Iteration III | Issue Prescription, Generate Invoice, Register Payment, Record Applicable Fees, transfer to RAMQ or pharmacies | Text kept, marked excluded | Not in the diagram, the design, the code or the schema |

## Decisions in the use case diagram

- **Actors.** Patient, Administrative Staff, Healthcare Professional and Clinic Administrator. The Clinic Administrator specializes Administrative Staff: in the code `Role.isAdministrative()` is true for both, and the Clinic Administrator has two more use cases of its own (resources and requirements) plus the administration use cases. Staff do not get the Clinic Administrator's use cases. External physicians are not actors: staff record their referrals.
- **Include and extend directions** follow the course (Larman): `<<include>>` points from the base to the included use case; `<<extend>>` points from the extending use case to the base, with its condition. The extension points are written in the base use cases (UC1: No slot (7a), Resources (9); UC2: Follow-up (5b); UC4: Resources (4a); Cancel: Freed slot; Offer by Phone: Patient declines).
- **Changes from Iteration II.** Issue Prescription (and UC2's Prescription extension point), Generate Invoice and Register Payment are removed (excluded from Iteration III). The Iteration II link "UC3 extends UC2" is not drawn: the use case text defines no extension point for it, and UC3 is started on its own. Added: Export Appointments to iCalendar, View Patient's Referrals and Create Professional User Account (the last two exist in the code but have no use case text yet). The Iteration II diagram ([`Iteration-II/use-case-diagram-iterationII.png`](../../Iteration-II/use-case-diagram-iterationII.png)) is kept unchanged.
- **Layout.** In the PlantUML source, `[norank]` on some arrows only keeps the actor-facing use cases in one column; it does not change any relationship.

## Data model decisions

- Surrogate `id INTEGER PRIMARY KEY` in every entity table; business identifiers (`patient_code`, `professional_code`, `appointment_number`, `referral_number`, `slot_code`, `service_code`, `record_number`, `employee_id`, `username`) are separate UNIQUE columns. Join tables (`professional_specialties`, `professional_locations`, `service_providers`, `availability_days`, `resource_requirements`, `appointment_resources`) use composite primary keys.
- `appointments (time_slot_id, professional_id)` references `time_slots (id, professional_id)`: an appointment can only occupy a slot of its own professional.
- A slot's availability is not stored; it is derived from the appointment and the offered waiting-list entry that reference it.
- Draft referrals are never stored, so `referrals.status` has no `DRAFT` value although `ReferralStatus.DRAFT` exists in Java.
- `patients.address` exists in the schema and, since Register Patient was added, in Java (`Patient.address`, mapped by `PatientMapper`).
- No table was added or changed for the final diagrams, Register Patient or Request Appointment. A patient's appointment request is an ordinary `appointments` row (status REQUESTED, `appointment_number` NULL, `time_slot_id` set) with its `appointment_resources` rows. `Appointment.slotReserved` is kept in memory only and has no column; the controller's unfinished workflows (for example `Console.currentRequest`) are never stored.

## OCL constraints (deliverable 5)

The six OCL invariants are in `Iteration-III/OCL/AppointmentTrackingSystem.ocl`. `Iteration-III/OCL/OCL-EXPLANATION.md` explains them, and `Iteration-III/OCL/OCL-VALIDATION.md` records how they were validated. They use only classes, attributes, association ends and query operations of the design class diagram. The open points listed here earlier were settled as follows:

- **Rule 5** uses `Appointment.allInstances()`, because the DCD has no association from `HealthcareProfessional` to `Appointment`.
- **Rule 4** uses the query `Availability.computeSlotPeriods()` for the recurrence pattern. A slot imported from CSV, which has no `Availability`, counts as availability.
- **Rule 2** has no exception. The unused public `Referral` constructor that can omit the referring professional is reported in `OCL-EXPLANATION.md`.
- **Rules 1 and 3** state their lifecycle qualification: a pending follow-up request (CO12) has no slot and no times, while a pending patient request (CO41) holds its reserved slot and has its times; a DRAFT referral is never stored.
- **Dates and times** are compared as ordered values, and intervals are half-open.

No class, attribute or association was added to the diagrams for the OCL.

## Regenerating

```
cd Iteration-III/UML
plantuml -DPLANTUML_LIMIT_SIZE=16384 -tpng Use-Case-Diagram-Iteration-III.puml System-Data-Model-Iteration-III.puml Views/*.puml
```

PlantUML needs Graphviz. The PNGs in the repository were rendered with PlantUML 1.2020.02 (the version installed in the build environment).

## Known gaps

- Use cases not implemented or partial: see the table above.
- Every implemented system operation has a contract (CO1 to CO64); updateResource and retireResource are neither implemented nor specified (`System-sequence-diagrams/System-operations.md`).
- The Iteration II interaction diagrams show the in-memory design. Iteration III versions exist for CO13, Register Patient (CO37), the submission of a patient request (CO41) and the confirmation of a reserved request (CO48, form A). The Iteration II domain model PNG still shows prescriptions and billing.
- A stored patient request has no appointment number, so it cannot be cancelled with Cancel Appointment (CO29); staff reject it (CO49).
- `Referral` in Java allows a missing clinical reason and priority while it is a draft; drafts are never stored.
