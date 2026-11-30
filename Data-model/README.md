# System Data Model (Iteration III)

`System-data-model.puml` / `.png` is the UML data model of the SQLite database. It matches `PoC/resources/schema.sql` exactly: 23 tables, same table and column names.

How to read it:
- each box is a table (`<<table>>`) and each line is a column with its SQLite type;
- `PK` is the primary key, `FK` a foreign key, `UNIQUE` and `NOT NULL` are the column constraints;
- each arrow is a foreign key, labelled with its column and its multiplicities.

## Mapping from the domain model

| Domain class | Table | Pattern |
|---|---|---|
| Patient, HealthcareProfessional, AdministrativeStaff (subclasses of the abstract Person) | `patients`, `healthcare_professionals`, `administrative_staff` | Concrete Table Inheritance: Person has no table |
| UserAccount | `user_accounts` | Foreign Key Mapping to exactly one person |
| ClinicLocation, MedicalSpecialty, ServiceType, Resource | `clinic_locations`, `medical_specialties`, `service_types`, `resources` | Identity Field |
| HealthcareProfessional * -- * MedicalSpecialty | `professional_specialties` | Association Table Mapping (`position` keeps the main specialty first) |
| HealthcareProfessional * -- * ClinicLocation | `professional_locations` | Association Table Mapping |
| ServiceType * -- * HealthcareProfessional (providers) | `service_providers` | Association Table Mapping |
| ResourceRequirement | `resource_requirements` | Association Table Mapping with `quantity_needed` |
| Appointment * -- * Resource | `appointment_resources` | Association Table Mapping |
| Availability (with its days of week) | `availabilities`, `availability_days` | Foreign Key Mapping, Dependent Mapping for the days |
| TimeSlot | `time_slots` | Foreign Key Mapping; `availability_id` is null for imported slots |
| Referral | `referrals` | Foreign Key Mapping |
| Appointment | `appointments` | Foreign Key Mapping; `time_slot_id` is UNIQUE, so a slot has at most one appointment |
| WaitingListEntry | `waiting_list_entries` | Foreign Key Mapping |
| ClinicalRecord, Consultation, Diagnosis (UC2) | `clinical_records`, `consultations`, `diagnoses` | Foreign Key Mapping, Dependent Mapping for diagnoses |
| ActivityLogEntry | `activity_log_entries` | Foreign Key Mapping |

## Conventions

- Identity Field: every table has a surrogate key `id INTEGER`. The identifiers shown to users (PT1, HP1, ST1, S0001, A00001, R1) are kept in separate UNIQUE columns (`patient_code`, `professional_code`, `service_code`, `slot_code`, `appointment_number`, `referral_number`).
- Dates are ISO `TEXT` (`2026-11-30`), times are `TEXT` `HH:MM`, date-times are ISO `TEXT`.
- Enumerations (status, priority, role, repetition, resource type) are `TEXT` holding the enum name, restricted by `CHECK`.
- Booleans are `INTEGER` 0/1.

## Iteration III changes

- Removed (excluded by the Board of Directors): Invoice, Payment, Medication, Prescription and PrescriptionLineItem.
- Added: `appointments.additional_notes`, the free text recorded when the appointment is closed and finalized.
- Some business rules are also enforced by the database, as triggers in `schema.sql`: a professional's time slots never overlap, and an appointment always lies inside the time slot it occupies. The full rules are specified in OCL.
