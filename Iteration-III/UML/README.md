# Iteration III UML

This folder holds the final Iteration III UML models that p03.iter3.pdf asks for, other than the design class diagram (which stays in `Class-diagram/`) and the iCalendar diagrams (in `Iteration-III/iCalendar/`).

## Authoritative diagrams

| Deliverable (p03.iter3.pdf) | Authoritative file | What it shows | Source of truth |
|---|---|---|---|
| 1. Updated use case diagram | `Use-Case-Diagram-Iteration-III.puml` / `.png` | Every use case in scope for Iteration III, grouped in packages inside the system boundary, with the four actors, include/extend/generalization relationships and extension points. UC1 to UC5 are marked critical. | `use-cases.md` |
| 2. Updated UML class diagram | `Class-diagram/Design-class-diagram.puml` / `.png` | All packages of the Java proof of concept: `ats.ui`, `ats.controller`, `ats.domain`, `ats.calendar`, `ats.persistence`. Details: `Class-diagram/README.md`. | Java code (`PoC/src/ats`) |
| 3. System Data Model in UML | `System-Data-Model-Iteration-III.puml` / `.png` | The 23 SQLite tables as `<<table>>` classes with primary keys, business identifiers, foreign keys, nullability, UNIQUE and CHECK constraints; one association per foreign key (46); notes on the 11 triggers, the 17 named indexes and where each scheduling rule is enforced. | `PoC/resources/schema.sql` |
| 4. iCal export: class view and sequence diagram | `Iteration-III/iCalendar/Class-View-iCalendar.puml`, `Sequence-Export-iCalendar.puml` (+ `.png`) | The Gateway pattern and one export run. Unchanged in Task 8: checked against the code, no factual difference found. | Java code |

Supplementary views (same content as the authoritative diagrams, split for reading):

- `Views/UC-View-Appointments-WaitingList`, `Views/UC-View-Consultations-Referrals`, `Views/UC-View-Availability-Resources-Admin`: parts of the use case diagram.
- `Class-diagram/Views/DCD-*-Iteration-III`: four views of the design class diagram, generated from it.

Also added in Iteration III, outside this folder: `System-sequence-diagrams/SSD-UC2-main-Iteration-III` (UC2 without the prescription loop, with `endConsultation(additionalNotes)`), `System-sequence-diagrams/SSD-ExportCalendar-Iteration-III`, and `Interaction-diagrams/UC2/CO13-endConsultation-Iteration-III`.

## Use case traceability: specified, implemented, deferred

"Specified" means the use case has text in `use-cases.md`. "Implemented" refers to the Java proof of concept; the number is the console menu option.

| Package | Use case | Specified | Proof of concept |
|---|---|---|---|
| Appointments | UC1 Book Appointment (critical) | Fully dressed | Implemented (5) |
| | Request Appointment | Brief | **Not implemented** for patients. Only follow-up requests (CO12) create Requested appointments. |
| | Confirm Pending Appointment | Brief | Implemented (13), for the stored follow-up requests |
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
| Administration and Access | Register Patient | Brief | **Not implemented**: the demo database is seeded with three patients |
| | Create Professional User Account | No text (Iteration III addition) | Implemented (7) |
| | Manage Healthcare Professionals | Brief | **Not implemented**: professionals come from the seed data and the CSV import |
| | Manage Clinic Locations | Brief | **Not implemented**: locations come from the seed data and the CSV import |
| | View Activity Log | Brief | **Not implemented** as a menu option: the log is stored (append-only) and read by `Console.getStoredActivityLog()` |
| | Log In | Brief | **Partial**: a demo account selector (`--user`, option 10), no password or authentication |
| Excluded by p03.iter3.pdf | Issue Prescription, Generate Invoice, Register Payment, Record Applicable Fees, transfer to RAMQ or pharmacies | Text kept, marked excluded | Not in the diagram, the design, the code or the schema |

## Decisions in the use case diagram

- **Actors.** Patient, Administrative Staff, Healthcare Professional and Clinic Administrator. The Clinic Administrator specializes Administrative Staff: in the code `Role.isAdministrative()` is true for both, and the Clinic Administrator has two more use cases of its own (resources and requirements) plus the administration use cases. Staff do not get the Clinic Administrator's use cases. External physicians are not actors: staff record their referrals.
- **Include and extend directions** follow the course (Larman): `<<include>>` points from the base to the included use case; `<<extend>>` points from the extending use case to the base, with its condition. The extension points are written in the base use cases (UC1: No slot (7a), Resources (9); UC2: Follow-up (5b); UC4: Resources (4a); Cancel: Freed slot; Offer by Phone: Patient declines).
- **Changes from Iteration II.** Issue Prescription (and UC2's Prescription extension point), Generate Invoice and Register Payment are removed (excluded by p03.iter3.pdf). The Iteration II link "UC3 extends UC2" is not drawn: the use case text defines no extension point for it, and UC3 is started on its own. Added: Export Appointments to iCalendar, View Patient's Referrals and Create Professional User Account (the last two exist in the code but have no use case text yet). The Iteration II diagram (`use-case-diagram-iterationII (1).png`) is kept unchanged.
- **Layout.** In the PlantUML source, `[norank]` on some arrows only keeps the actor-facing use cases in one column; it does not change any relationship.

## Data model decisions

- Surrogate `id INTEGER PRIMARY KEY` in every entity table; business identifiers (`patient_code`, `professional_code`, `appointment_number`, `referral_number`, `slot_code`, `service_code`, `record_number`, `employee_id`, `username`) are separate UNIQUE columns. Join tables (`professional_specialties`, `professional_locations`, `service_providers`, `availability_days`, `resource_requirements`, `appointment_resources`) use composite primary keys.
- `appointments (time_slot_id, professional_id)` references `time_slots (id, professional_id)`: an appointment can only occupy a slot of its own professional.
- A slot's availability is not stored; it is derived from the appointment and the offered waiting-list entry that reference it.
- Draft referrals are never stored, so `referrals.status` has no `DRAFT` value although `ReferralStatus.DRAFT` exists in Java.
- `patients.address` exists in the schema (domain attribute) but not yet in Java.
- No table was added or changed in Task 8.

## Readiness for OCL (deliverable 5, Task 9)

The design class diagram already contains every class, attribute, association end and query operation that the six OCL rules need. Times are `LocalTime` and dates `LocalDate`; the OCL will need these treated as ordered types (or compared through a documented query). All intervals are half-open: `[s1, e1)` and `[s2, e2)` overlap if and only if `s1 < e2 and s2 < e1`, which is exactly `TimeSlot.overlaps(d, start, end)`.

| # | Rule | Context class | Attributes and association ends to use | Existing query operations | Already enforced by |
|---|---|---|---|---|---|
| 1 | Start time before end time | `Appointment`, `TimeSlot`, `Availability` | `Appointment.startTime`, `Appointment.endTime` (both `[0..1]`: null for an unscheduled request); `TimeSlot.startTime`, `TimeSlot.endTime`; `Availability.startTime`, `Availability.endTime` | `TimeSlot.getDurationMinutes()` | Schema CHECKs on the three tables; Java checks in `Availability.specify` and the CSV import |
| 2 | A referral has a referring professional | `Referral` | `Referral.issuedBy : HealthcareProfessional [1]`; `Referral.status` | `HealthcareProfessional.practisesAtClinic()`, `isExternal()` (internal or external referrer) | `referrals.issued_by_professional_id NOT NULL`; `Referral.draft` and `Referral.received` require it |
| 3 | A referral requests a specialty or a professional | `Referral` | `Referral.requestedSpecialty : MedicalSpecialty [0..1]`, `Referral.requestedProfessional : HealthcareProfessional [0..1]`, `Referral.status` (a `DRAFT` may still lack both) | none needed | Schema CHECK on `referrals`; `Referral.submit` refuses a draft without a request |
| 4 | An appointment lies within the professional's availability | `Appointment` (and `TimeSlot`) | `Appointment.timeSlot [0..1]`, `Appointment.professional [0..1]`, `Appointment.date`, `startTime`, `endTime`; `TimeSlot.professional [1]`, `TimeSlot.date`, `startTime`, `endTime`, `TimeSlot.availability [0..1]`; `Availability.professional`, `fromDate`, `toDate`, `startTime`, `endTime` | `Availability.computeSlotPeriods() : SlotPeriod [*]` (the periods the pattern generates, with `SlotPeriod.date`, `start`, `end`) | Composite FK and the within-slot triggers (appointment inside its slot, same professional). A slot imported from CSV has no `Availability`: the slot itself is then the professional's availability. |
| 5 | No double-booking of a professional | `HealthcareProfessional` (or `Appointment`) | `HealthcareProfessional.timeSlots [*]`, `TimeSlot.occupant : Appointment [0..1]`; or `Appointment.professional`, `date`, `startTime`, `endTime`, `status` | `TimeSlot.overlaps(d, start, end)`, `Appointment.isActive()` (Requested, Confirmed, Arrived) | Slot no-overlap triggers + UNIQUE `appointments.time_slot_id` |
| 6 | No double-booking of a resource beyond its quantity | `Resource` | `Resource.quantity`, `Resource.allocated : Appointment [*]`; `Appointment.serviceType`, `Appointment.timeSlot`, `Appointment.status`; `ServiceType.requirements : ResourceRequirement [*]`, `ResourceRequirement.resource`, `ResourceRequirement.quantityNeeded` | `ServiceType.getQuantityNeeded(r)`, `Resource.hasCapacity(ts, q, booking)`, `TimeSlot.overlaps(...)`, `Appointment.isActive()` | Application only at booking time (`Resource.hasCapacity`, re-checked with `AppointmentMapper.quantityInUse` in the transaction); the DB guards later quantity changes |

Points to settle in Task 9 (no change was made in Task 8):

- `HealthcareProfessional` has no navigable association to its appointments; rule 5 navigates through `timeSlots.occupant`, or uses `Appointment.allInstances()`.
- Rule 4 has no stored day-of-week on `TimeSlot`; use `Availability.computeSlotPeriods()` (an existing query) rather than inventing an attribute.
- `Referral` can be built with no referring professional through the unused public constructor `Referral(String, LocalDate, String, Patient, MedicalSpecialty, HealthcareProfessional)` and `Referrals.record(...)`, which nothing in the program calls. Rule 2 holds for every referral the program creates or stores.

## Regenerating

```
cd Iteration-III/UML
plantuml -DPLANTUML_LIMIT_SIZE=16384 -tpng Use-Case-Diagram-Iteration-III.puml System-Data-Model-Iteration-III.puml Views/*.puml
```

PlantUML needs Graphviz. The PNGs in the repository were rendered with PlantUML 1.2020.02 (the version installed in the build environment).

## Known gaps (not fixed in Task 8)

- Use cases not implemented or partial: see the table above.
- No operation contracts yet for the operations added in Iteration III (listed at the end of `System-sequence-diagrams/Operation-contracts.md`).
- The Iteration II interaction diagrams show the in-memory design; only CO13 has an Iteration III version. The Iteration II domain model PNG still shows prescriptions and billing.
- `Referral` in Java allows a missing clinical reason and priority while it is a draft; drafts are never stored.
