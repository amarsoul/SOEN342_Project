-- =====================================================================
-- Appointment Tracking System - SQLite schema (Iteration III)
-- Source: Iteration-III/Planning/SQLITE-SCHEMA-PROPOSAL.sql (approved, corrected version:
--         23 tables, 11 triggers, 17 named indexes). Executable DDL only: the
--         documentation queries Q1-Q3 at the end of the proposal are not included.
-- Installed by ats.persistence.SchemaInstaller, one statement at a time, in one transaction.
-- Target: SQLite 3.35+ (any version bundled with org.xerial:sqlite-jdbc 3.4x)
--
-- Conventions (see DOMAIN-DATABASE-MAPPING.md, section 1)
--   * Identity Field (Lecture 23): every table has a meaningless surrogate key
--     `id INTEGER PRIMARY KEY` (SQLite rowid alias). Business-facing identifiers
--     that the existing Java code already shows to users (PT1, HP1, ST1, S0001,
--     A00001, R1) are kept in separate UNIQUE `*_code` / `*_number` columns.
--   * LocalDate      -> TEXT 'YYYY-MM-DD'          (LocalDate.toString())
--   * LocalTime      -> TEXT 'HH:MM'               (formatted "HH:mm", zero-padded,
--                       so text comparison = time comparison)
--   * LocalDateTime  -> TEXT 'YYYY-MM-DDTHH:MM:SS' (ISO-8601)
--   * Java enum      -> TEXT holding Enum.name(), restricted by CHECK ... IN (...)
--   * boolean        -> INTEGER 0/1 with CHECK
--   * Optional association (0..1) -> nullable FOREIGN KEY column
--   * Many-to-many association    -> link table (Association Table Mapping)
--   * Intervals are half-open [start, end): two intervals overlap iff
--       start1 < end2 AND start2 < end1    (09:00-09:30 and 09:30-10:00 do NOT overlap)
--
-- Deliberately NOT persisted (excluded by p03.iter3.pdf, "External Systems"):
--   Invoice, InvoiceLineItem, Payment, Prescription, PrescriptionLineItem,
--   Medication, ServiceType.fee, ServiceType.ramqCovered.
-- Connection set-up required by every connection (see TRANSACTIONS-AND-INTEGRITY.md):
--   PRAGMA foreign_keys = ON;   -- SQLite enforces FKs only when this is on
-- Transactions: plain SQL BEGIN IMMEDIATE / COMMIT / ROLLBACK (and SAVEPOINT) with JDBC
--   auto-commit left ON; never Connection.setAutoCommit(false) (TRANSACTIONS-AND-INTEGRITY.md §1).
-- =====================================================================

PRAGMA foreign_keys = ON;

-- ---------------------------------------------------------------------
-- 1. Clinic, specialties
-- ---------------------------------------------------------------------

-- ClinicLocation. The single Clinic (domain: Clinic Operates ClinicLocation 1..*)
-- is not a table: there is exactly one clinic, see OPEN-DECISIONS.md D-17.
CREATE TABLE clinic_locations (
    id          INTEGER PRIMARY KEY,
    name        TEXT    NOT NULL UNIQUE COLLATE NOCASE,   -- Java looks locations up by name (locationId = name, CO23/CO35)
    address     TEXT,                                     -- null for locations created by CSV import (CO26: not invented)
    phone       TEXT
);

-- MedicalSpecialty. CSV import creates specialties by name with no code (CO26).
CREATE TABLE medical_specialties (
    id          INTEGER PRIMARY KEY,
    code        TEXT    UNIQUE,                           -- specialtyId in CO15/CO28; null until set (multiple NULLs allowed)
    name        TEXT    NOT NULL UNIQUE COLLATE NOCASE
);

-- ---------------------------------------------------------------------
-- 2. People and accounts
--    Person is abstract; mapped with "table per concrete class" (horizontal
--    mapping, Lecture 23): each concrete subclass repeats first/last name, phone.
--    No query in the system needs "all persons" polymorphically.
-- ---------------------------------------------------------------------

CREATE TABLE patients (
    id                INTEGER PRIMARY KEY,
    patient_code      TEXT    NOT NULL UNIQUE,            -- Java Patient.patientId ("PT1")
    first_name        TEXT    NOT NULL,
    last_name         TEXT    NOT NULL,
    phone             TEXT,
    date_of_birth     TEXT    CHECK (date_of_birth IS NULL OR date(date_of_birth) = date_of_birth),
    address           TEXT,                               -- domain attribute; not yet in Java
    insurance_number  TEXT    UNIQUE                      -- RAMQ or private number; null if none (Patients.add)
);
CREATE INDEX ix_patients_name ON patients (last_name, first_name);

-- HealthcareProfessional subtree (Nurse, Physician, ExternalPhysician) mapped to ONE
-- table (single-table inheritance, Lecture 23): the subclasses add no attribute except
-- ExternalPhysician.practiceAddress. `profession` (Java) holds the title ("Dr.", "Nurse
-- Practitioner"); `is_external` is the discriminator for ExternalPhysician.
CREATE TABLE healthcare_professionals (
    id                INTEGER PRIMARY KEY,
    professional_code TEXT    NOT NULL UNIQUE,            -- Java HealthcareProfessional.id ("HP1")
    licence_number    TEXT    UNIQUE,                     -- professionalId in contracts; null after CSV import
    first_name        TEXT    NOT NULL,
    last_name         TEXT    NOT NULL,
    phone             TEXT,
    profession        TEXT    NOT NULL,
    is_external       INTEGER NOT NULL DEFAULT 0 CHECK (is_external IN (0, 1)),
    practice_address  TEXT,                               -- ExternalPhysician only
    CHECK (is_external = 1 OR practice_address IS NULL)
);
CREATE INDEX ix_hp_name ON healthcare_professionals (last_name, first_name);  -- CSV import finds by name

CREATE TABLE administrative_staff (
    id          INTEGER PRIMARY KEY,
    employee_id TEXT    NOT NULL UNIQUE,
    first_name  TEXT    NOT NULL,
    last_name   TEXT    NOT NULL,
    phone       TEXT
);

-- UserAccount Identifies exactly one Person (domain 0..1 -- 1). Because Person is
-- mapped per concrete class, the reference is three nullable FKs with an
-- "exactly one" CHECK. A Clinic Administrator is administrative staff with role
-- CLINIC_ADMINISTRATOR (domain note (G)).
CREATE TABLE user_accounts (
    id               INTEGER PRIMARY KEY,
    username         TEXT    NOT NULL UNIQUE COLLATE NOCASE,
    role             TEXT    NOT NULL CHECK (role IN ('PATIENT', 'ADMINISTRATIVE_STAFF',
                                                      'HEALTHCARE_PROFESSIONAL', 'CLINIC_ADMINISTRATOR')),
    patient_id       INTEGER UNIQUE REFERENCES patients (id),
    professional_id  INTEGER UNIQUE REFERENCES healthcare_professionals (id),
    staff_id         INTEGER UNIQUE REFERENCES administrative_staff (id),
    CHECK ((patient_id IS NOT NULL) + (professional_id IS NOT NULL) + (staff_id IS NOT NULL) = 1),
    CHECK (role <> 'PATIENT'                 OR patient_id      IS NOT NULL),
    CHECK (role <> 'HEALTHCARE_PROFESSIONAL' OR professional_id IS NOT NULL),
    CHECK (role NOT IN ('ADMINISTRATIVE_STAFF', 'CLINIC_ADMINISTRATOR') OR staff_id IS NOT NULL)
);

-- HealthcareProfessional Specializes-in MedicalSpecialty (* -- 0..*)
CREATE TABLE professional_specialties (
    professional_id INTEGER NOT NULL REFERENCES healthcare_professionals (id) ON DELETE CASCADE,
    specialty_id    INTEGER NOT NULL REFERENCES medical_specialties (id),
    position        INTEGER NOT NULL DEFAULT 0,  -- keeps Java LinkedHashSet order (getMainSpecialty = first)
    PRIMARY KEY (professional_id, specialty_id)
);

-- HealthcareProfessional Practises-at ClinicLocation (* -- 0..*)
CREATE TABLE professional_locations (
    professional_id INTEGER NOT NULL REFERENCES healthcare_professionals (id) ON DELETE CASCADE,
    location_id     INTEGER NOT NULL REFERENCES clinic_locations (id),
    PRIMARY KEY (professional_id, location_id)
);

-- ---------------------------------------------------------------------
-- 3. Services, availability, time slots
-- ---------------------------------------------------------------------

CREATE TABLE service_types (
    id                 INTEGER PRIMARY KEY,
    service_code       TEXT    NOT NULL UNIQUE,           -- Java ServiceType.id ("ST1"), serviceTypeId in contracts
    name               TEXT    NOT NULL,
    duration_minutes   INTEGER NOT NULL CHECK (duration_minutes > 0),
    requires_referral  INTEGER NOT NULL CHECK (requires_referral IN (0, 1)),
    specialty_id       INTEGER REFERENCES medical_specialties (id)   -- Belongs-to 0..1
    -- fee / ramqCovered intentionally omitted (billing excluded in Iteration III)
);

-- HealthcareProfessional Provides ServiceType (* -- *)
CREATE TABLE service_providers (
    service_type_id  INTEGER NOT NULL REFERENCES service_types (id) ON DELETE CASCADE,
    professional_id  INTEGER NOT NULL REFERENCES healthcare_professionals (id) ON DELETE CASCADE,
    PRIMARY KEY (service_type_id, professional_id)
);
CREATE INDEX ix_service_providers_hp ON service_providers (professional_id);

-- Availability (UC5). Stored so that a professional's existing availabilities can be
-- shown by startAvailability() (CO22) and each TimeSlot keeps its Generates link.
CREATE TABLE availabilities (
    id                     INTEGER PRIMARY KEY,
    professional_id        INTEGER NOT NULL REFERENCES healthcare_professionals (id),
    location_id            INTEGER NOT NULL REFERENCES clinic_locations (id),
    from_date              TEXT    NOT NULL CHECK (date(from_date) = from_date),
    to_date                TEXT    NOT NULL CHECK (date(to_date) = to_date),
    repetition             TEXT    NOT NULL CHECK (repetition IN ('DAILY', 'WEEKLY', 'MONTHLY')),
    day_of_month           INTEGER CHECK (day_of_month BETWEEN 1 AND 31),
    start_time             TEXT    NOT NULL CHECK (start_time GLOB '[0-2][0-9]:[0-5][0-9]'),
    end_time               TEXT    NOT NULL CHECK (end_time   GLOB '[0-2][0-9]:[0-5][0-9]'),
    slot_duration_minutes  INTEGER NOT NULL CHECK (slot_duration_minutes > 0),
    CHECK (from_date <= to_date),
    CHECK (start_time < end_time),
    CHECK (repetition <> 'MONTHLY' OR day_of_month IS NOT NULL)
);

-- Availability.daysOfWeek : DayOfWeek [0..7] (multi-valued attribute -> its own table,
-- instead of a list stored in one column). 1 = MONDAY ... 7 = SUNDAY (DayOfWeek.getValue()).
CREATE TABLE availability_days (
    availability_id INTEGER NOT NULL REFERENCES availabilities (id) ON DELETE CASCADE,
    day_of_week     INTEGER NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    PRIMARY KEY (availability_id, day_of_week)
);

-- TimeSlot. isAvailable is NOT stored: it is derived (true iff no appointment row
-- references the slot through appointments.time_slot_id). Storing it would duplicate
-- state that can drift. An offered slot (Is-offered) stays "available", exactly as
-- CO21's note says; the offer lives in waiting_list_entries.offered_slot_id.
CREATE TABLE time_slots (
    id               INTEGER PRIMARY KEY,
    slot_code        TEXT    NOT NULL UNIQUE,             -- Java TimeSlot.id ("S0001"), slotId in contracts
    professional_id  INTEGER NOT NULL REFERENCES healthcare_professionals (id),   -- Available-during
    location_id      INTEGER NOT NULL REFERENCES clinic_locations (id),          -- Located-at
    availability_id  INTEGER REFERENCES availabilities (id),                    -- Generates; null when imported (CO26)
    slot_date        TEXT    NOT NULL CHECK (date(slot_date) = slot_date),
    start_time       TEXT    NOT NULL CHECK (start_time GLOB '[0-2][0-9]:[0-5][0-9]'),
    end_time         TEXT    NOT NULL CHECK (end_time   GLOB '[0-2][0-9]:[0-5][0-9]'),
    CHECK (start_time < end_time),
    UNIQUE (id, professional_id)       -- target of the composite FK from appointments (OCL rule 4)
);
CREATE INDEX ix_time_slots_hp_date ON time_slots (professional_id, slot_date, start_time);

-- A professional's slots never overlap, at any location (CO23 7b, CO24, CO26).
-- Half-open test; touching slots are allowed.
CREATE TRIGGER trg_time_slots_no_overlap_insert
BEFORE INSERT ON time_slots
WHEN EXISTS (SELECT 1 FROM time_slots t
             WHERE t.professional_id = NEW.professional_id
               AND t.slot_date       = NEW.slot_date
               AND t.start_time      < NEW.end_time
               AND NEW.start_time    < t.end_time)
BEGIN
    SELECT RAISE(ABORT, 'time slot overlaps an existing slot of the professional');
END;

CREATE TRIGGER trg_time_slots_no_overlap_update
BEFORE UPDATE OF professional_id, slot_date, start_time, end_time ON time_slots
WHEN EXISTS (SELECT 1 FROM time_slots t
             WHERE t.id <> NEW.id
               AND t.professional_id = NEW.professional_id
               AND t.slot_date       = NEW.slot_date
               AND t.start_time      < NEW.end_time
               AND NEW.start_time    < t.end_time)
BEGIN
    SELECT RAISE(ABORT, 'time slot overlaps an existing slot of the professional');
END;

-- ---------------------------------------------------------------------
-- 4. Referrals
-- ---------------------------------------------------------------------

-- Only submitted referrals are stored: a Draft referral is session state of UC3 and is
-- either submitted (CO18 -> Open) or deleted (CO19). Hence no 'DRAFT' value here and
-- referral_number is NOT NULL. See DOMAIN-DATABASE-MAPPING.md, Referral.
CREATE TABLE referrals (
    id                         INTEGER PRIMARY KEY,
    referral_number            TEXT    NOT NULL UNIQUE,
    patient_id                 INTEGER NOT NULL REFERENCES patients (id),                  -- Concerns
    issued_by_professional_id  INTEGER NOT NULL REFERENCES healthcare_professionals (id),  -- Issued-by  (OCL rule 2)
    recorded_by_user_id        INTEGER REFERENCES user_accounts (id),                      -- Recorded-by (external referrals only)
    requested_specialty_id     INTEGER REFERENCES medical_specialties (id),               -- Requests-specialty 0..1
    requested_professional_id  INTEGER REFERENCES healthcare_professionals (id),          -- Requests-professional 0..1
    clinical_reason            TEXT    NOT NULL,
    priority                   TEXT    NOT NULL CHECK (priority IN ('URGENT', 'HIGH', 'ROUTINE')),
    status                     TEXT    NOT NULL CHECK (status IN ('OPEN', 'SCHEDULED', 'COMPLETED', 'CANCELLED')),
    date_issued                TEXT    NOT NULL CHECK (date(date_issued) = date_issued),
    -- OCL rule 3: a referral requests a specialty or a professional (or both)
    CHECK (requested_specialty_id IS NOT NULL OR requested_professional_id IS NOT NULL)
);
CREATE INDEX ix_referrals_patient ON referrals (patient_id, status);
CREATE INDEX ix_referrals_specialty ON referrals (requested_specialty_id);

-- ---------------------------------------------------------------------
-- 5. Clinical record and consultations (UC2, without prescriptions)
-- ---------------------------------------------------------------------

-- Patient Has ClinicalRecord (1 -- 1). Created together with the patient (Register Patient).
CREATE TABLE clinical_records (
    id             INTEGER PRIMARY KEY,
    record_number  TEXT    NOT NULL UNIQUE,
    patient_id     INTEGER NOT NULL UNIQUE REFERENCES patients (id),
    date_opened    TEXT    NOT NULL CHECK (date(date_opened) = date_opened)
);

-- ---------------------------------------------------------------------
-- 6. Appointments
-- ---------------------------------------------------------------------

-- Life cycle (domain AppointmentStatus): REQUESTED -> CONFIRMED -> ARRIVED -> COMPLETED,
-- CANCELLED or NO_SHOW. Rows are written when an appointment is SAVED:
--   * UC1 bookings: on confirmAppointment() (CO5), as CONFIRMED. The unfinished UC1 booking
--     (CO2-CO4) is session state and is not stored (see TRANSACTIONS-AND-INTEGRITY.md T1).
--   * Follow-up requests (CO12): stored as REQUESTED with no slot, number or professional.
-- date / start_time / end_time are copied from the occupied slot when it is selected (CO4);
-- they stay after a cancellation breaks Occupies (CO29), which iCal export and history need.
-- end_time is NEW: the domain model has no Appointment.endTime (see OPEN-DECISIONS.md D-05).
CREATE TABLE appointments (
    id                          INTEGER PRIMARY KEY,
    appointment_number          TEXT    UNIQUE,                                   -- null while REQUESTED (CO5 sets it)
    status                      TEXT    NOT NULL CHECK (status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED',
                                                                   'COMPLETED', 'CANCELLED', 'NO_SHOW')),
    patient_id                  INTEGER NOT NULL REFERENCES patients (id),               -- Booked-for
    booked_by_user_id           INTEGER NOT NULL REFERENCES user_accounts (id),          -- Booked-by
    service_type_id             INTEGER NOT NULL REFERENCES service_types (id),          -- Is-for
    professional_id             INTEGER REFERENCES healthcare_professionals (id),        -- Scheduled-with 0..1
    time_slot_id                INTEGER UNIQUE,                                         -- Occupies 0..1 (at most one appointment per slot)
    referral_id                 INTEGER REFERENCES referrals (id),                       -- Results-in (Referral 0..1 -- * Appointment)
    follow_up_of_consultation_id INTEGER REFERENCES consultations (id),                  -- Requests-follow-up (CO12)
    preferred_time_frame        TEXT,                                                    -- domain: String (CO3 dates, CO12 free text)
    appointment_date            TEXT    CHECK (appointment_date IS NULL OR date(appointment_date) = appointment_date),
    start_time                  TEXT    CHECK (start_time IS NULL OR start_time GLOB '[0-2][0-9]:[0-5][0-9]'),
    end_time                    TEXT    CHECK (end_time   IS NULL OR end_time   GLOB '[0-2][0-9]:[0-5][0-9]'),
    arrival_time                TEXT,                                                    -- set by Register Patient Arrival
    additional_notes            TEXT,                                                    -- NEW (p03.iter3.pdf): free text when closing
    -- the occupied slot belongs to the professional the appointment is scheduled with (OCL rule 4)
    FOREIGN KEY (time_slot_id, professional_id) REFERENCES time_slots (id, professional_id),
    -- OCL rule 1: start time earlier than end time (text comparison of zero-padded HH:MM)
    CHECK (start_time IS NULL OR end_time IS NULL OR start_time < end_time),
    -- date, start and end are set together
    CHECK ((appointment_date IS NULL AND start_time IS NULL AND end_time IS NULL)
        OR (appointment_date IS NOT NULL AND start_time IS NOT NULL AND end_time IS NOT NULL)),
    -- a saved, booked appointment has a number, a professional, a slot and its times
    CHECK (status IN ('REQUESTED', 'CANCELLED')
        OR (appointment_number IS NOT NULL AND professional_id IS NOT NULL
            AND time_slot_id IS NOT NULL AND appointment_date IS NOT NULL)),
    -- a slot is held only by a professional's appointment
    CHECK (time_slot_id IS NULL OR professional_id IS NOT NULL),
    -- CO29: cancelling breaks Occupies, so a cancelled appointment holds no slot
    CHECK (status <> 'CANCELLED' OR time_slot_id IS NULL)
    -- additional_notes: no status CHECK on purpose; which statuses "close" an
    -- appointment is OPEN-DECISIONS.md D-04
);
CREATE INDEX ix_appointments_hp_date      ON appointments (professional_id, appointment_date);
CREATE INDEX ix_appointments_patient_date ON appointments (patient_id, appointment_date);
CREATE INDEX ix_appointments_referral     ON appointments (referral_id);
CREATE INDEX ix_appointments_status       ON appointments (status);

-- OCL rule 4 (part 2): a booked appointment lies within the slot it occupies, i.e. within
-- the professional's schedule (domain: "a professional's schedule is the set of TimeSlots
-- they are Available-during"). Times are copied from the slot by CO4, so this only guards
-- against mapper errors.
CREATE TRIGGER trg_appointments_within_slot_insert
BEFORE INSERT ON appointments
WHEN NEW.time_slot_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM time_slots t
        WHERE t.id = NEW.time_slot_id
          AND t.slot_date   = NEW.appointment_date
          AND t.start_time <= NEW.start_time
          AND NEW.end_time <= t.end_time)
BEGIN
    SELECT RAISE(ABORT, 'appointment is not within the time slot it occupies');
END;

CREATE TRIGGER trg_appointments_within_slot_update
BEFORE UPDATE OF time_slot_id, appointment_date, start_time, end_time ON appointments
WHEN NEW.time_slot_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM time_slots t
        WHERE t.id = NEW.time_slot_id
          AND t.slot_date   = NEW.appointment_date
          AND t.start_time <= NEW.start_time
          AND NEW.end_time <= t.end_time)
BEGIN
    SELECT RAISE(ABORT, 'appointment is not within the time slot it occupies');
END;

-- OCL rule 4 (part 3): the same invariant seen from the slot's side. An occupied slot
-- may still change (for example be extended), but not so that it stops containing the
-- appointment that occupies it: same professional, same date, slot.start <= appt.start
-- and appt.end <= slot.end. Unoccupied slots are not affected. (No operation updates
-- slots today; this guards future operations and mapper errors.)
CREATE TRIGGER trg_time_slots_occupied_update
BEFORE UPDATE OF professional_id, slot_date, start_time, end_time ON time_slots
WHEN EXISTS (SELECT 1 FROM appointments a
             WHERE a.time_slot_id = OLD.id
               AND NOT (a.professional_id  = NEW.professional_id
                        AND a.appointment_date = NEW.slot_date
                        AND NEW.start_time    <= a.start_time
                        AND a.end_time        <= NEW.end_time))
BEGIN
    SELECT RAISE(ABORT, 'time slot is occupied by an appointment it would no longer contain');
END;

-- Consultation is Conducted-during exactly one Appointment (0..1 -- 1).
-- end_time IS NULL  <=>  the consultation is still underway (CO13 sets it).
-- Declared after appointments in the logical model; SQLite resolves FKs at use time,
-- so the forward reference from appointments.follow_up_of_consultation_id is valid.
CREATE TABLE consultations (
    id                         INTEGER PRIMARY KEY,
    appointment_id             INTEGER NOT NULL UNIQUE REFERENCES appointments (id),   -- Conducted-during
    clinical_record_id         INTEGER NOT NULL REFERENCES clinical_records (id),      -- Contains
    consultation_date          TEXT    NOT NULL CHECK (date(consultation_date) = consultation_date),
    start_time                 TEXT    NOT NULL CHECK (start_time GLOB '[0-2][0-9]:[0-5][0-9]'),
    end_time                   TEXT    CHECK (end_time IS NULL OR end_time GLOB '[0-2][0-9]:[0-5][0-9]'),
    observations               TEXT,
    treatment_recommendations  TEXT,
    follow_up_requirements     TEXT,
    CHECK (end_time IS NULL OR start_time <= end_time)
);
CREATE INDEX ix_consultations_record ON consultations (clinical_record_id);

-- Diagnosis: clinical data recorded during a consultation (CO9). Kept: it is part of the
-- in-scope consultation workflow, not of the excluded prescription workflow.
CREATE TABLE diagnoses (
    id               INTEGER PRIMARY KEY,
    consultation_id  INTEGER NOT NULL REFERENCES consultations (id) ON DELETE CASCADE,  -- Records (composition)
    code             TEXT    NOT NULL,
    description      TEXT    NOT NULL
);
CREATE INDEX ix_diagnoses_consultation ON diagnoses (consultation_id);

-- ---------------------------------------------------------------------
-- 7. Resources (Iteration II)
-- ---------------------------------------------------------------------

-- A Resource is a POOL of identical units ("how many are available at the same time",
-- domain note (G)); individual rooms / devices are not modelled. HumanRole = a staffing
-- category, never a named person.
CREATE TABLE resources (
    id           INTEGER PRIMARY KEY,
    name         TEXT    NOT NULL UNIQUE COLLATE NOCASE,          -- resourceName in CO36
    type         TEXT    NOT NULL CHECK (type IN ('ROOM', 'EQUIPMENT', 'HUMAN_ROLE')),
    quantity     INTEGER NOT NULL CHECK (quantity > 0),
    location_id  INTEGER REFERENCES clinic_locations (id)          -- Located-at 0..1 (CO35)
);

-- ResourceRequirement = association class of ServiceType Requires Resource.
-- quantity_needed <= resources.quantity is checked by defineResourceRequirement() (CO36)
-- and re-checked by the triggers below; lowering resources.quantity is guarded by the
-- trg_resources_quantity_* triggers after appointment_resources.
CREATE TABLE resource_requirements (
    service_type_id  INTEGER NOT NULL REFERENCES service_types (id) ON DELETE CASCADE,
    resource_id      INTEGER NOT NULL REFERENCES resources (id),
    quantity_needed  INTEGER NOT NULL CHECK (quantity_needed > 0),
    PRIMARY KEY (service_type_id, resource_id)
);

CREATE TRIGGER trg_resource_requirements_quantity
BEFORE INSERT ON resource_requirements
WHEN NEW.quantity_needed > (SELECT quantity FROM resources WHERE id = NEW.resource_id)
BEGIN
    SELECT RAISE(ABORT, 'quantityNeeded exceeds the resource quantity');
END;

CREATE TRIGGER trg_resource_requirements_quantity_update
BEFORE UPDATE OF quantity_needed, resource_id ON resource_requirements
WHEN NEW.quantity_needed > (SELECT quantity FROM resources WHERE id = NEW.resource_id)
BEGIN
    SELECT RAISE(ABORT, 'quantityNeeded exceeds the resource quantity');
END;

-- Appointment Is-allocated Resource (* -- *). The allocated quantity is NOT stored:
-- domain note (G) says it is the quantityNeeded of the appointment's ServiceType
-- requirement (OPEN-DECISIONS.md D-09). Rows are kept after cancellation as a record
-- (CO29 note); the capacity rule counts only REQUESTED / CONFIRMED / ARRIVED appointments.
-- Capacity (OCL rule 6) is enforced by the application inside the booking transaction.
CREATE TABLE appointment_resources (
    appointment_id  INTEGER NOT NULL REFERENCES appointments (id) ON DELETE CASCADE,
    resource_id     INTEGER NOT NULL REFERENCES resources (id),
    PRIMARY KEY (appointment_id, resource_id)
);
CREATE INDEX ix_appointment_resources_resource ON appointment_resources (resource_id);

-- Resource quantity may not drop below what is already committed (the pool model is kept:
-- no individual units). Increases are always allowed.
-- (a) Never below the quantityNeeded of any service requirement (mirror of the
--     resource_requirements triggers above).
CREATE TRIGGER trg_resources_quantity_below_requirement
BEFORE UPDATE OF quantity ON resources
WHEN NEW.quantity < (SELECT COALESCE(MAX(quantity_needed), 0)
                     FROM resource_requirements WHERE resource_id = NEW.id)
BEGIN
    SELECT RAISE(ABORT, 'resource quantity is below the quantityNeeded of a service requirement');
END;

-- (b) OCL rule 6: never below what active overlapping appointments already use. For every
--     active appointment a allocated this resource, the derived quantities (D-09) of all
--     active appointments overlapping a (a included) must still fit. This is CO21 rule 4
--     re-applied to each existing booking with the new quantity (same conservative sum, D-22).
CREATE TRIGGER trg_resources_quantity_below_allocations
BEFORE UPDATE OF quantity ON resources
WHEN NEW.quantity < OLD.quantity AND EXISTS (
        SELECT 1
        FROM appointments a
        JOIN appointment_resources ar ON ar.appointment_id = a.id AND ar.resource_id = NEW.id
        WHERE a.status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED')
          AND (SELECT COALESCE(SUM(rr.quantity_needed), 0)
               FROM appointments b
               JOIN appointment_resources br ON br.appointment_id = b.id AND br.resource_id = NEW.id
               JOIN resource_requirements rr ON rr.service_type_id = b.service_type_id
                                            AND rr.resource_id = NEW.id
               WHERE b.status IN ('REQUESTED', 'CONFIRMED', 'ARRIVED')
                 AND b.appointment_date = a.appointment_date
                 AND b.start_time < a.end_time
                 AND a.start_time < b.end_time) > NEW.quantity)
BEGIN
    SELECT RAISE(ABORT, 'resource quantity is below what active overlapping appointments already use');
END;

-- ---------------------------------------------------------------------
-- 8. Waiting list (Iteration II)
-- ---------------------------------------------------------------------

CREATE TABLE waiting_list_entries (
    id                           INTEGER PRIMARY KEY,                -- entryId (CO30-CO34); see OPEN-DECISIONS.md D-11
    patient_id                   INTEGER NOT NULL REFERENCES patients (id),               -- Concerns
    added_by_user_id             INTEGER NOT NULL REFERENCES user_accounts (id),          -- Added-by
    requested_professional_id    INTEGER REFERENCES healthcare_professionals (id),        -- Requests-professional 0..1
    requested_specialty_id       INTEGER REFERENCES medical_specialties (id),             -- Requests-specialty 0..1
    requested_service_type_id    INTEGER REFERENCES service_types (id),                   -- Requests-service 0..1
    from_date                    TEXT    CHECK (from_date IS NULL OR date(from_date) = from_date),
    to_date                      TEXT    CHECK (to_date   IS NULL OR date(to_date)   = to_date),
    reason                       TEXT    NOT NULL,
    priority                     TEXT    NOT NULL CHECK (priority IN ('URGENT', 'HIGH', 'ROUTINE')),
    status                       TEXT    NOT NULL CHECK (status IN ('WAITING', 'OFFERED', 'OFFER_DECLINED',
                                                                    'SCHEDULED', 'REMOVED')),
    date_requested               TEXT    NOT NULL,                   -- LocalDateTime ISO; tie-break for ordering (CO29)
    offered_slot_id              INTEGER UNIQUE REFERENCES time_slots (id),   -- Is-offered 0..1 -- 0..1
    resulting_appointment_id     INTEGER UNIQUE REFERENCES appointments (id), -- Results-in 0..1 -- 0..1
    -- CO28: at least a professional, a specialty or a date range
    CHECK (requested_professional_id IS NOT NULL OR requested_specialty_id IS NOT NULL
           OR (from_date IS NOT NULL AND to_date IS NOT NULL)),
    CHECK ((from_date IS NULL) = (to_date IS NULL)),
    CHECK (from_date IS NULL OR from_date <= to_date),
    -- an entry holds an offered slot exactly while it is OFFERED (CO30-CO33, CO5)
    CHECK ((status = 'OFFERED') = (offered_slot_id IS NOT NULL)),
    -- an entry is SCHEDULED exactly when it resulted in an appointment (CO5)
    CHECK ((status = 'SCHEDULED') = (resulting_appointment_id IS NOT NULL))
);
-- filter used by cancelAppointment() (CO29): status = 'WAITING'. The ORDER BY must rank the
-- text priority explicitly (alphabetical order would put HIGH before URGENT):
--   ORDER BY CASE priority WHEN 'URGENT' THEN 1 WHEN 'HIGH' THEN 2 ELSE 3 END, date_requested
CREATE INDEX ix_wle_status_priority ON waiting_list_entries (status, priority, date_requested);
CREATE INDEX ix_wle_patient ON waiting_list_entries (patient_id);

-- ---------------------------------------------------------------------
-- 9. Activity log
-- ---------------------------------------------------------------------

-- Append-only. Every contract that says "An ActivityLogEntry was created" inserts one row
-- in the same transaction as the change it records.
CREATE TABLE activity_log_entries (
    id                    INTEGER PRIMARY KEY,
    logged_at             TEXT    NOT NULL,                              -- timestamp, LocalDateTime ISO
    action                TEXT    NOT NULL,
    record_type           TEXT    NOT NULL,
    performed_by_user_id  INTEGER NOT NULL REFERENCES user_accounts (id),   -- Performed-by
    patient_id            INTEGER REFERENCES patients (id)                   -- Concerns 0..1
);
CREATE INDEX ix_activity_log_time    ON activity_log_entries (logged_at);
CREATE INDEX ix_activity_log_patient ON activity_log_entries (patient_id);

-- Make the log append-only at the database level (accountability requirement).
CREATE TRIGGER trg_activity_log_no_update
BEFORE UPDATE ON activity_log_entries
BEGIN
    SELECT RAISE(ABORT, 'activity log entries cannot be changed');
END;

CREATE TRIGGER trg_activity_log_no_delete
BEFORE DELETE ON activity_log_entries
BEGIN
    SELECT RAISE(ABORT, 'activity log entries cannot be deleted');
END;
