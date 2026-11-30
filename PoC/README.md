# PoC - Appointment Tracking System

Console PoC of the Appointment Tracking System. Since Iteration 3 the data is saved in a
SQLite database, so everything you create is still there when you start the program again.

Menu options:
1. Import availability from CSV
2. Export availability to CSV
3. Search availability (UC4)
4. Make availability (UC5)
5. Book an appointment (UC1)
6. Register patient arrival
7. Create a professional user account
8. Start or resume a consultation (UC2: observations, diagnoses, recommendations, follow-up
   request, completion with additional notes)
9. View a consultation
10. Switch user (demo account selector)
11. Issue a referral (UC3, professional)
12. Record an external referral (staff)
13. Confirm or reject a pending appointment request (staff)
14. View a patient's referrals

The menu shows the options of the current user's role; the controller (`Console`) checks the
role again for every operation, so a hidden option cannot be used either.

## Requirements
- Java 17 or newer (tested with 17 and 21)
- Maven 3.8 or newer (it downloads the SQLite JDBC driver and JUnit the first time)

## Build and run
All commands are run from the `PoC` folder.

    mvn clean test          # compile and run the automated tests
    mvn package             # build target/ats.jar (runs the tests too)
    java -jar target/ats.jar

Options (any order, all optional):

| Option | Meaning |
|---|---|
| `--db FILE` | database file to use. Default: `data/ats.db` (relative to the folder you start from) |
| `--today YYYY-MM-DD` | fixes the system date, so the sample data is in the future |
| `--user USERNAME` | works as this existing account. Default: `admin` |
| `--reset` | deletes the selected database file, after you type `yes`, and starts a new one |

Examples:

    java -jar target/ats.jar --db data/ats.db
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db
    java -jar target/ats.jar --today 2026-11-17 --db /tmp/demo.db
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db --user atremblay

### Database file
- The file and its folder are created automatically the first time.
- **First start (new database):** the schema (`resources/schema.sql`) is installed and the
  starting data is added: the Main Clinic, 3 specialties, 3 service types (ST1-ST3), 3 patients
  (PT1-PT3), the staff member E001 and the user account `admin`. The program says
  "New database ... created with the starting data."
- **Later starts:** the existing data is loaded and never replaced; the starting data is not
  added again ("Database ... loaded.").
- Professionals and time slots come from the CSV import (option 1, `data/availability.csv`)
  or from Make availability (option 4).
- A file that is not a database of this program is refused and left unchanged.
- `*.db` files are ignored by Git. Do not commit them.

### Reset
`--reset` only touches the file given with `--db` (or `data/ats.db`) and its SQLite journal
files (`-journal`, `-wal`, `-shm`). It asks for confirmation; anything other than `yes` keeps
the data. It refuses to delete a folder or a file that is not a SQLite database. You can also
simply delete the file yourself while the program is closed.

### Without Maven (manual javac)
Maven is the recommended way. If you compile by hand you need the SQLite driver jar
(`sqlite-jdbc-3.46.1.3.jar`, from Maven Central) and the `resources` folder on the classpath.
On Windows use `;` instead of `:`.

    javac -cp lib/sqlite-jdbc-3.46.1.3.jar -d out $(find src -name "*.java")
    java -cp out:resources:lib/sqlite-jdbc-3.46.1.3.jar ats.ui.Menu --today 2026-11-17

## Users and roles (not a real log in)
The schema stores no password, so **`--user` and option 10 only select an account; they are a
development and demo feature, not authentication.** Anyone at the keyboard can pick any account.
A real log in (passwords, sessions) is outside this PoC.

- A new database has one account, `admin` (Administrative Staff).
- **Give a professional an account:** as `admin`, import the CSV (option 1) so the professional
  exists, then option 7: enter the professional id (for example `HP1`) and a new username (3 to
  30 letters, digits, `.`, `_` or `-`, for example `atremblay`). The account is linked to the
  existing professional; no second person is created. Importing a CSV never creates accounts.
- **Use it:** restart with `--user atremblay`, or choose option 10 and type the username. Switching
  drops any unfinished booking or availability; an underway consultation stays stored.

| Operation | Administrative Staff / Clinic Administrator | Healthcare Professional |
|---|---|---|
| Import, export, make availability, book, register arrival, create accounts | yes | no |
| Record an external referral, confirm or reject a pending request | yes | no |
| Search availability, search patients, view a patient's referrals | yes | yes |
| Issue a referral (UC3) | no | yes, if they practise at a clinic location |
| Start, record, complete or view a consultation | no ("access denied", logged) | only for appointments scheduled with them |

## Register patient arrival (option 6, staff)
Search the patient (name, RAMQ, birth date or phone); the program lists that patient's
appointments for today; enter the appointment number. Only a CONFIRMED appointment of that patient
scheduled today can be marked ARRIVED. The arrival time and a log entry are saved together.

## Record a consultation (option 8, professional)
1. Run with `--user <professional's username>` (or option 10). Option 8 lists your appointments
   of today; enter the appointment number. The patient must have arrived (option 6).
2. The clinical record summary is shown, and a consultation sub-menu opens:
   - `1` observations (several lines; end with a line containing only `.`); they replace earlier ones
   - `2` a diagnosis: a code (for example ICD-10) and a description; repeat for more
   - `3` treatment recommendations and follow-up requirements (Enter skips one)
   - `4` request a follow-up appointment: service type and date range. It is saved as REQUESTED,
     with no slot, professional or number yet; staff confirm or reject it with option 13.
   - `5` complete: optional **additional notes** (free text, several lines, end with `.`), saved
     on the appointment. At least one clinical entry (observations, a diagnosis, a treatment
     recommendation or a follow-up requirement) is required; no diagnosis is required.
   - `0` back to the main menu: the consultation stays underway and is resumed with option 8,
     also after a restart. Leaving never completes the appointment.
3. Option 9 shows a recorded consultation again, to its professional only.

## Issue a referral (option 11, professional)
Search the patient; a draft referral opens in a sub-menu: `1` requested specialty (it must be practised
by a professional at a clinic location; the program lists them), `2` a requested professional (instead
of, or with, the specialty), `3` clinical reason and priority (URGENT, HIGH or ROUTINE), `4` submit,
`0` cancel. Missing information is reported and the draft stays open to be corrected. If the patient
already has an active referral for the same specialty (or professional) the program warns and asks
"Submit anyway"; it does not forbid it. The draft is never stored: only a submitted referral is saved,
as OPEN with the next number (R1, R2, ...). Cancelling, leaving or switching user discards the draft.

## Record an external referral (option 12, staff)
For a referral received from a physician outside the clinic. Search the patient and type the physician's
licence number. A physician already recorded is found by licence; a new one needs a first and last name
(the practice address is optional) and is saved as an external physician (EP1, EP2, ...): not a clinic
professional, no slots, no services, no user account. Then the requested specialty and/or professional,
the clinical reason, the priority and the date the referral was issued (not in the future). The
referral is saved as OPEN, issued by the external physician and recorded by your account. Incomplete
data is refused with the reason; nothing is invented. The details of a physician already recorded are
not changed here: a different name or address, or an address for a physician recorded without one, is
refused (leave them empty).

## View a patient's referrals (option 14, staff and professionals)
Shows each referral's number, request, priority, referring physician, status and the appointments
booked with it. The clinical reason is shown only to the professional who issued the referral, the
professional it requests, or a professional with an appointment booked with it; never to staff.

## Book a referral-only service (option 5)
ST2 (Cardiology) needs a referral: an OPEN or SCHEDULED referral of the same patient that requests
Cardiology or the professional of the chosen slot, issued through option 11 or recorded through
option 12. The appointment details show the referral, its priority and who referred the patient. On
confirmation the referral is checked again in the database, stored with the appointment and becomes
SCHEDULED (it can serve further appointments). A referral recorded by another running program is seen
after a restart.

## Confirm or reject a pending appointment (option 13, staff)
Lists the appointment requests that are still pending (in this version: the follow-up requests made
during consultations), with the service, the preferred dates and the consultation they come from.
Choose one, then `C` to see the free slots of that service inside the preferred dates, pick a slot and
confirm: the appointment gets its number, professional, slot and times and becomes CONFIRMED (the
referral rule, resources and waiting list offers are checked as in a booking). Or `R` to reject: the
request becomes CANCELLED and is kept, with its link to the consultation. If another program decided
the same request first, yours is refused and nothing changes.

## Tests
`mvn clean test` runs 204 JUnit 5 tests on the real SQLite driver (no mock database). Every
test uses an in-memory database or a temporary file, never `data/ats.db`.

- `ats.persistence`: schema and triggers, transactions and savepoints, schema installer,
  mapper round trips, loading, seeding
- `ats.controller`: booking (including the date-range fix and two simultaneous bookings),
  make availability, CSV import/export, restart (identifiers continue after a restart),
  user roles, arrival, consultations, follow-up requests, clinical transactions, referrals (UC3 and
  external), referral bookings, pending appointment confirmation
- `ats.ui`: the real program driven by scripted input, with restarts, `--reset`, `--user`, the
  consultation scenario and the referral and confirmation scenario

## How persistence works
- **Data Mapper** (`ats.persistence`): one mapper per aggregate does all the SQL. The domain
  classes (`ats.domain`) contain no SQL and no `java.sql` import.
- **Identity maps:** the registries (`ats.domain.Registries`) hold one Java object per row.
  `DataLoader` fills them at start-up and rebuilds the links (slot -> appointment,
  referral -> appointments, resource allocations).
- **Database ids and business codes are separate:** `PT1`, `HP1`, `S0001`, `A00001` stay as they
  were; each object also keeps its database id. After a restart the counters continue from the
  highest stored number (S0009 -> S0010, not S0001).
- **Transactions:** every change is saved in one transaction (`Database.inTransaction`, SQL
  `BEGIN IMMEDIATE`/`COMMIT`/`ROLLBACK`). If saving fails, nothing is stored and the program
  reloads its data from the database, so memory and database agree again.
- **Booking:** an unfinished booking is not saved. On confirm the slot, the referral and the
  resources are checked again in the database, so a slot booked by another program in the
  meantime is refused; the database also refuses two appointments in one slot.
- **CSV import:** the header is checked first; each row is saved in its own savepoint, so a bad
  row is rejected without undoing the good ones. A row with Status `Booked` is rejected (there is
  no appointment to attach it to); an empty or `Available` status, or no Status column, is
  accepted.
- **Clinical data:** each patient's clinical record (`clinical_records`, opened with the patient);
  consultations (`consultations`: date, start and end time, observations, treatment
  recommendations, follow-up requirements; no end time = underway) and their diagnoses
  (`diagnoses`); on the appointment: status, `arrival_time`, `additional_notes` and, for a
  follow-up request, `follow_up_of_consultation_id`. Each clinical operation is saved at once in
  one transaction and only changes its own columns; notes are never replaced by an empty value.
  A recommendation field left blank keeps the value stored in the database (also one saved by
  another program). Two programs cannot complete the same consultation twice.
- **Referrals:** a UC3 draft lives only in the session (the schema has no DRAFT status); submitting
  stores it as OPEN with its log entry in one transaction. External physicians are rows of
  `healthcare_professionals` with `is_external = 1` and `practice_address`; an external referral stores
  the physician as `issued_by_professional_id` and the staff account as `recorded_by_user_id`. Numbers
  continue from the highest stored one, also when another program saved one meanwhile.
- **Pending requests:** confirming updates the REQUESTED row only if it is still REQUESTED (and rechecks
  the slot, resources, offer and referral in the same transaction); rejecting sets it to CANCELLED.
  The `follow_up_of_consultation_id` link is never changed.
- **Activity log:** each successful change adds a log entry in the same transaction. Opening a
  clinical record and every denied attempt are logged too. The table is append-only.

## Limitations (not in this PoC yet)
- No real authentication (see Users and roles). No patient accounts in the console, and no menu to
  create Clinic Administrator accounts.
- Not implemented: Request Appointment by a patient (so the pending list holds the follow-up
  requests), cancel, reschedule and no-show of confirmed appointments, setting a referral to COMPLETED
  or CANCELLED, the waiting-list menus and telephone offers, resource menus, View Activity Log, the iCal
  export. Prescriptions, payments and invoices are
  excluded from Iteration III. Rows of tables not used yet (for example waiting-list entries) are
  kept untouched.
- Resource requirements are not editable; when a menu to raise a requirement is added it must
  check the existing bookings (D-09).
- Two programs on the same database: each sees the other's changes only after a restart, but
  a booking is always checked against the database before it is saved.

## Packages
- `ats.domain`: domain classes and registries (including `ClinicalRecord`, `Consultation`,
  `Diagnosis`, `Role`, `Referral` with its draft life cycle, external physicians in
  `HealthcareProfessional`)
- `ats.controller`: Console (controller), ReferralWarning and CsvFile
- `ats.persistence`: Database, SchemaInstaller, mappers, DataLoader, Seeder
- `ats.ui`: Menu (console UI and start-up)
