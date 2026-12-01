# Design Validation: Design Class Diagram (Iteration III)

This file records how `Design-class-diagram.puml` was checked against the Java proof of concept, and what differences remain. The Iteration II validation (UC1 to UC3 interaction diagrams) is kept in `Iteration-II/DESIGN-VALIDATION-Iteration-II.md`.

## 1. Method

1. The production classes were compiled (`mvn clean test`, 284 tests passing on JDK 17) and dumped with `javap -p` (all fields and methods, including private ones).
2. A script read the diagram and the dump and checked, for every class box:
   - the class exists in Java (the 16 mappers drawn in one box are checked one by one);
   - every operation in the box is a Java method of that class with the same name and the same number of parameters, so no operation is invented;
   - every attribute in the box is a Java field, record component or enum constant of that class;
   - every role name on an association end is a field of the class that holds it, and the field's type mentions the class at the other end;
   - `Prescription`, `PrescriptionLineItem`, `Medication`, `Medications`, `Invoice` and `Payment` appear neither in the diagram nor in the code.
3. The script was tested on purpose with three injected errors (an invented operation, a wrong parameter count, a wrong role name); it reported all three.
4. Multiplicities were compared by hand with the Java field types (single reference or collection, null allowed or not) and with `schema.sql` (NOT NULL, UNIQUE). Where they differ, the schema is used and the difference is listed in section 4.
5. Package dependencies were checked with `grep` on the `import` lines.

## 2. Results

| Check | Result |
|---|---|
| Class boxes in the diagram | 70 boxes, covering 85 Java types (the 16 grouped mappers counted one by one) |
| Operations checked against Java (name and parameter count) | 188 of 188 match |
| Attributes checked against Java fields | 135 of 135 match |
| Association role names checked against Java fields and types | 75 of 75 match |
| Excluded classes in the diagram or the code | none |
| Java types without a box of their own | 12 private or helper types: `CalendarExportSelection.Mode` (shown as the type of `mode`), `Codes`, `Console.RowPlan`, `Console.Step`, `Database.Work`, `Database.VoidWork`, `Mapper.RowReader`, `Menu.EndOfInput`, `SchemaInstaller.Result`, `SchemaInstaller.SchemaObject`, `SchemaInstaller.State`, `Seeder.Outcome` |
| `ats.domain` imports `java.sql`, `ats.persistence`, `ats.controller` or `ats.calendar` | no |
| `ats.persistence` imports `ats.controller` or `ats.calendar` | no |
| `ats.calendar` imports anything from `ats` except `ats.domain.CalendarEvent` | no |

The four views in `Views/DCD-*-Iteration-III.puml` are generated from the integrated diagram and pass the same check.

## 3. Associations checked

| Association (holder → target) | Multiplicity | Java field | Schema |
|---|---|---|---|
| Appointment ↔ TimeSlot (`timeSlot` / `occupant`) | 0..1 – 0..1 | both single references | `appointments.time_slot_id` UNIQUE, nullable; composite FK with `professional_id` |
| Appointment → Patient (`patient`) | * – 1 | final reference | NOT NULL |
| Appointment → UserAccount (`bookedBy`) | * – 1 | final reference | NOT NULL |
| Appointment → ServiceType (`serviceType`) | * – 1 | reference | NOT NULL |
| Appointment → HealthcareProfessional (`professional`) | * – 0..1 | reference | nullable (null while Requested) |
| Appointment ↔ Referral (`referral` / `appointments`) | * – 0..1 | reference / list | `referral_id` nullable |
| Appointment ↔ Resource (`resources` / `allocated`) | * – * | two lists | `appointment_resources` |
| Consultation ↔ Appointment (`appointment` / `consultation`) | 0..1 – 1 | both references | `consultations.appointment_id` UNIQUE NOT NULL |
| Consultation ↔ Appointment (`followUps` / `followUpOf`) | 0..1 – * | list / reference | `appointments.follow_up_of_consultation_id` nullable |
| ClinicalRecord ◆→ Consultation (`consultations`) | 1 – * | list, created by `newConsultation` | `consultations.clinical_record_id` NOT NULL |
| Consultation ◆→ Diagnosis (`diagnoses`) | 1 – * | list, created by `newDiagnosis` | NOT NULL, ON DELETE CASCADE |
| Patient ↔ ClinicalRecord | 1 – 0..1 | both references | `clinical_records.patient_id` UNIQUE NOT NULL |
| Patient ↔ Referral (`referrals` / `patient`) | 1 – * | list / reference | NOT NULL |
| Referral → HealthcareProfessional (`issuedBy`) | * – 1 | reference | NOT NULL |
| Referral → HealthcareProfessional (`requestedProfessional`), → MedicalSpecialty (`requestedSpecialty`) | * – 0..1 | references | nullable; CHECK one of the two |
| Referral → UserAccount (`recordedBy`) | * – 0..1 | reference | nullable (external referrals only) |
| HealthcareProfessional ↔ TimeSlot (`timeSlots` / `professional`) | 1 – * | list / reference | NOT NULL |
| HealthcareProfessional ↔ Availability (`availabilities` / `professional`) | 1 – * | list / reference | NOT NULL |
| HealthcareProfessional → MedicalSpecialty, ClinicLocation | * – * | two sets | join tables |
| TimeSlot → Availability (`availability`) | * – 0..1 | reference | nullable (imported slots) |
| TimeSlot ↔ WaitingListEntry (`offer` / `offeredSlot`) | 0..1 – 0..1 | both references | `offered_slot_id` UNIQUE |
| WaitingListEntry → Appointment (`appointment`) | 0..1 – 0..1 | reference | `resulting_appointment_id` UNIQUE |
| ServiceType ◆→ ResourceRequirement → Resource | 1 – *, * – 1 | list / reference | composite PK, ON DELETE CASCADE |
| ServiceType → HealthcareProfessional (`providers`) | * – * | list | `service_providers` |
| UserAccount → Person (`person`) | 0..1 – 1 | reference | one UNIQUE nullable FK per kind of person, CHECK exactly one |
| ActivityLogEntry → UserAccount (`performedBy`), → Patient (`concerns`) | * – 1, * – 0..1 | record components | NOT NULL / nullable |
| Console → CalendarGateway (`calendarGateway`) | 1 – 1 | interface reference | — |
| IcsCalendarGateway ..▷ CalendarGateway; → IcsWriter (`writer`) | realization; 1 – 1 | `implements`; reference | — |
| Mapper → Database (`db`); Mappers ◆→ Mapper | * – 1; 1 – 17 | protected field; 17 public fields | — |

## 4. Differences kept on purpose, and implementation notes

These are documented, not fixed: Task 8 changes no Java code and no schema.

1. **Draft referrals.** `ReferralStatus.DRAFT` exists in Java; drafts are kept in memory only and are never stored, so the schema's `status` CHECK has no `DRAFT`. While a referral is a draft, `referralNumber`, `clinicalReason` and `priority` may be null in Java (shown `[0..1]`); in the database they are NOT NULL.
2. **Unused legacy referral constructor.** `Referral(String, LocalDate, String, Patient, MedicalSpecialty, HealthcareProfessional)` and `Referrals.record(...)` are public but called nowhere. They would create a referral without a referring professional. The diagram shows `issuedBy` as `1` because every referral the program creates (through `Referral.draft` or `Referral.received`) or stores has one. Suggested follow-up: remove them or make them check the referring professional.
3. **`UserAccount 0..1 → 1 Person`.** Java does not stop two accounts from pointing at the same person; the schema does (UNIQUE `patient_id`, `professional_id`, `staff_id`). The diagram follows the schema.
4. **`Patient 1 – 0..1 ClinicalRecord`.** `PatientMapper.insert` opens a clinical record for every patient it stores, so every stored patient has one, but neither the `Patient` class nor the schema requires it; `0..1` is what both allow.
5. **`UserAccount.role` is a `String`** in Java and `role()` converts it to `Role`. The diagram shows both.
6. **`Console` creates `IcsCalendarGateway`** as the default gateway (a dependency on the concrete class, drawn as `<<create>>`). All other uses go through the interface.
7. **`Menu` uses `Database` and `Seeder` directly** at start-up (`launch`), to open the file and seed a new database before the `Console` exists. No menu option uses them.
8. **Identifiers typed as `long`.** Waiting-list operations take `entryId : long` in Java; the contracts CO30 to CO34 write `entryId: String`. The value is the entry's database id.
9. **Professional identifiers.** Contracts CO16 and CO22 identify a professional by `licenceNumber`; `HealthcareProfessionals.find` accepts the professional's id (`HP1`) or the licence number, so the contracts' form still works.

## 5. Readiness for OCL

The classes, attributes, association ends and query operations that the six OCL rules of p03.iter3.pdf will use are listed in `Iteration-III/UML/README.md`, section "Readiness for OCL". No OCL expression is written yet (Task 9).
