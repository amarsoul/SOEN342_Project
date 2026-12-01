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
15. Cancel or reschedule an appointment (staff)
16. Waiting list and telephone offers (staff; a patient account sees only its own requests)
17. Resources and service requirements (staff view them; the clinic administrator changes them)
18. Export appointments to iCalendar (.ics) (administrative staff and the clinic administrator)
19. Register a new patient (administrative staff and the clinic administrator)
20. Request an appointment (a patient account for itself; administrative staff and the clinic
    administrator for a patient). It is printed after option 16 so that 18, 19 and 0 stay together.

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
| `--setup-clinic-admin USERNAME` | demo set-up: adds a Clinic Administrator account (and its staff member) if it does not exist |

Examples:

    java -jar target/ats.jar --db data/ats.db
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db
    java -jar target/ats.jar --today 2026-11-17 --db /tmp/demo.db
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db --user atremblay
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db --setup-clinic-admin cadmin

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

- A new database has one account, `admin` (Administrative Staff). It is never given the Clinic
  Administrator role silently.
- **Clinic Administrator (resources):** start once with `--setup-clinic-admin cadmin`. This adds the
  staff member "Clinic Administrator" and the account `cadmin` (role CLINIC_ADMINISTRATOR), then
  option 10 `cadmin`. Running it again with the same name changes nothing; a name already used by
  another role is refused.
- **Give a professional an account:** as `admin`, import the CSV (option 1) so the professional
  exists, then option 7: enter the professional id (for example `HP1`) and a new username (3 to
  30 letters, digits, `.`, `_` or `-`, for example `atremblay`). The account is linked to the
  existing professional; no second person is created. Importing a CSV never creates accounts.
- **Give a patient an account:** when registering the patient (option 19), type a username (same
  rules as above). The account has the role PATIENT and is linked to that new patient only. Leave the
  username empty to register the patient without an account.
- **Use it:** restart with `--user atremblay`, or choose option 10 and type the username. Switching
  drops any unfinished booking or availability; an underway consultation stays stored.

| Operation | Administrative Staff / Clinic Administrator | Healthcare Professional |
|---|---|---|
| Import, export, make availability, book, register arrival, create accounts | yes | no |
| Record an external referral, confirm or reject a pending request | yes | no |
| Search availability, search patients, view a patient's referrals | yes | yes |
| Issue a referral (UC3) | no | yes, if they practise at a clinic location |
| Start, record, complete or view a consultation | no ("access denied", logged) | only for appointments scheduled with them |
| Cancel or reschedule an appointment, waiting list, telephone offers | yes | no |
| View resources and requirements | yes | no |
| Add a resource, define a service requirement | Clinic Administrator only | no |
| Export appointments to iCalendar (option 18) | yes | no |
| Register a new patient (option 19) | yes | no |
| Request an appointment for a patient (option 20) | yes | no |

A patient account (created with option 19) may request an appointment (option 20) and a waiting
list placement for its own patient only (always ROUTINE), and see its own waiting list entries. It
cannot register patients, search patients, book appointments directly (option 5) or confirm
requests. A patient account is chosen with `--user` or option 10: this is a demo account selector,
not authentication.

## Register a new patient (option 19, staff)
Enter the first and last name (required), the date of birth (required, YYYY-MM-DD, not in the
future), then the optional phone, address and health insurance number (RAMQ or a private insurer),
and an optional username for a demo patient account. Press Enter to skip an optional field.

- The program gives the next patient id (`PT4`, `PT5`, ...) and opens the patient's clinical record
  with the matching number (`CR4`, ...). The number is read from the database inside the transaction,
  so it continues after a restart and is never given twice when two programs use the same file.
- An insurance number that is not given is stored as empty (NULL); no number is invented. A number
  already registered for another patient is refused (case and spaces around it are ignored).
- A username already used by any account (case ignored) is refused; then nothing is saved.
- The patient, the clinical record, the optional account and the log entries are saved in one
  transaction: if any of them fails, nothing is saved.
- The success message shows the patient id and the record number, and only the last two characters
  of the insurance number.
- The new patient can be searched and booked right away (option 5): this is UC1 extension 3a,
  "no patient matches", followed by Register Patient. Option 5 itself is unchanged, so register the
  patient with option 19 first, then book with option 5.

## Request an appointment (option 20)
- **As a patient:** start with `--user <username>` (an account created with option 19), choose
  option 20, then the service type, the from and to dates and one of the proposed slots, and answer
  `y` to submit. No patient id is asked: the request is always for the account's own patient.
- **As staff:** option 20, search the patient (name, RAMQ, birth date or phone), then the same steps.
- Proposed slots: from today on inside the dates, of a professional who provides the service, free,
  long enough, with enough resources, not offered to a waiting list patient, and, if the service
  needs a referral, of a professional covered by one of the patient's own Open or Scheduled referrals.
  They are sorted by date, time, professional and slot id; only a slot of the last search is accepted.
- On submission the slot is checked again in the database and the request is saved in one
  transaction: one appointment row with status REQUESTED and **no appointment number**, its slot,
  professional, date and times, service, requester and referral, the resource allocations and a log
  entry. The slot is now held: nobody else can book or request it. The message is "Appointment
  request submitted. Status: REQUESTED. Awaiting administrative confirmation." with the date, time,
  service and professional. The referral stays as it was until staff confirm the request.
- Answering `n`, or the end of the input, before submission saves nothing and frees the slot.
- No slot found: answer `W` to ask for a place on the waiting list (a patient: ROUTINE, for itself;
  staff choose the priority), or `n` to stop. Nothing is placed without that answer.
- A slot offered to a waiting list patient is never proposed: offers are still accepted through
  booking (option 5). A rejected request does not start a telephone offer (only a cancellation or a
  reschedule does, CO30).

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
Lists the appointment requests that are still pending, oldest first. There are two kinds:

- **Follow-up request** (made during a consultation, CO12): no slot yet. Choose it, then `C` to see
  the free slots of that service inside the preferred dates, pick a slot and confirm: the appointment
  gets its number, professional, slot and times and becomes CONFIRMED (the referral rule, resources
  and waiting list offers are checked as in a booking). Or `R` to reject: the request becomes
  CANCELLED and is kept, with its link to the consultation.
- **Patient request** (option 20): it already holds a slot, shown as "Reserved slot". The choices
  are `C` to confirm that same slot (no new search; the same row gets the next appointment number
  and becomes CONFIRMED, its referral becomes SCHEDULED, its resources are kept, not allocated a
  second time), `R` to reject (CANCELLED, no number, the slot and the resources are free again, the
  history is kept), or `0` to go back. Going back, answering `n` or leaving the program never frees
  the reserved slot.

If another program decided or changed the same request first, yours is refused, the data is reloaded
and nothing changes.

## Cancel or reschedule an appointment (option 15, staff)
Search the patient, choose one of their requested, confirmed or arrived appointments, then:
- `C` cancels it (CO29): it becomes CANCELLED and keeps its number, referral, resource rows and
  history; the slot is released (`time_slot_id` becomes empty) and its capacity is free again. The
  referral and any consultation are not changed (an appointment with a consultation is refused). The
  program shows the waiting list patients eligible for the freed slot, ranked URGENT, HIGH, ROUTINE,
  then oldest request, and offers to call the first one.
- `R` reschedules a CONFIRMED appointment: give new dates, choose one of the proposed slots (a
  professional who provides the service and whom the referral covers, free, not offered, enough
  resources; the appointment's own resource use does not count) and confirm. The same appointment
  keeps its number; the old slot is freed and shown with its eligible waiting list patients; the
  resources follow; the move is logged. The referral status is unchanged.

## Waiting list and telephone offers (option 16)
- **1 Request a placement (CO28):** patient, then a professional, a specialty or a date range (at
  least one), optionally a service type, a reason and the priority. When a booking (option 5) finds no
  slot, answer `W` to add the patient instead (CO20); nothing is booked and no number is used.
- **2 View** the active list (or every entry, closed ones included). Clinical reasons of referrals are
  never shown here; the entry shows only the reason typed for the placement.
- **3 Offer by phone a freed slot (CO30):** only a slot freed by a cancellation or a reschedule (option
  15) in this session, and not booked again since, can be offered; the menu lists them. An ordinary
  free slot is refused. The eligible entries are listed in ranking order; the first
  one not yet called for this slot is proposed. The slot is then held for that patient: it is hidden
  from searches and other bookings, also in another program and after a restart. If the patient
  accepts, book the slot for them with option 5: the entry becomes SCHEDULED in the same transaction.
  Answering an offer (booking it, 4 or 5 below) works in any later session, also after a restart.
- **4 Declined (CO31):** OFFER_DECLINED, the slot is released (no log entry, as in CO31).
- **5 Not answered (CO32):** WAITING again, logged; this program remembers it for that slot until you
  switch user, so the next patient can be called.
- **6 Remove (CO33):** any entry not SCHEDULED or REMOVED; an offer it held is released.
- **7 Priority (CO34):** only a WAITING entry; the ranking changes at once.

Entries are never deleted; their number is the database id.

## Resources and requirements (option 17)
- **1 View** the resources and what each service needs (staff and the clinic administrator).
- **2 Add a resource (CO35, Clinic Administrator):** a unique name (case ignored), ROOM, EQUIPMENT or
  HUMAN_ROLE, a quantity of at least 1, and a clinic location (none for a human role).
- **3 Define a requirement (CO36, Clinic Administrator):** service, resource and quantity needed (1 to
  the resource's quantity). An existing requirement is updated. A change that would make bookings
  already made at overlapping times need more than the quantity is refused and nothing changes (D-09).
- From then on searches, bookings, confirmations and reschedules count the resource: a slot is
  proposed only if enough units are free during its time (back-to-back appointments do not overlap).

## Export appointments to iCalendar (option 18, staff)
Writes the booked appointments to a standard `.ics` file that Google Calendar, Outlook or Apple
Calendar can import. Only Administrative Staff and the Clinic Administrator see and may use it
(`Console` checks the role; a professional or a patient account is refused). `--user` is only the
demo account selector, not a log in.

- **1 By healthcare professional:** a clinic professional's id (`HP1`, or the licence number). An
  external physician (`EP1`) is refused.
- **2 By patient:** a patient id (`PT1`).
- **3 By referral type:** `INTERNAL` (the referral was issued by a clinic professional) or `EXTERNAL`
  (issued by an external physician). Appointments without a referral are not in either list.
  *Team assumption:* the schema has no referral type column, so the type is derived from the issuing
  professional (`HealthcareProfessional.isExternal()`, column `is_external`); nothing was added.
- **0 Cancel.**

Then: a start date `YYYY-MM-DD` (Enter = today, `SystemDate.today()`; there is no end date), the
output file (Enter = `data/exports/appointments.ics`, relative to the folder you start from) and,
if the file exists, whether to replace it. The summary gives the number of appointments, the
selection, the start date and the full file path, or says that no appointment matched (the file is
then a valid calendar with no event).

Example (after booking a few appointments):

    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db
    18, 1, HP2, Enter, data/exports/hp2.ics
    Exported 2 appointments for professional HP2 from 2026-11-30.
    Calendar file: /.../PoC/data/exports/hp2.ics

**What is exported.** Booked appointments on or after the start date: status CONFIRMED, ARRIVED,
COMPLETED or NO_SHOW (a no-show still had its booked time; there is no no-show operation yet), with
a number, a professional, a slot and a start before the end. Not exported: CANCELLED appointments,
REQUESTED ones without a slot (pending follow-up requests) and unfinished bookings (they are not
saved). Order: date, start time, appointment number, id; exporting the same data twice gives the
same events (only DTSTAMP, the export time, changes).

**Event content.** `SUMMARY:Booked appointment`; `DESCRIPTION`: appointment number, service and
professional; `LOCATION`: the clinic location; `UID:appointment-<database id>@ats.soen342` (stable,
no personal data). Times: the clinic is in `America/Toronto`; `DTSTART` and `DTEND` are written in
UTC (`...Z`), daylight saving time included. An appointment that starts at a valid time is
converted normally, so one across a change lasts the real elapsed time (01:30-03:30 on the spring
day is one hour). One that starts inside the skipped spring hour (02:00-02:59, which does not exist)
starts at the same time one hour later (02:15 becomes 03:15) and keeps its booked length.
`DTSTAMP` is the real export instant (`Instant.now()`), whatever time zone the computer is set to;
`--today` only changes the default start date.

The file is UTF-8 with CRLF line ends, `VERSION:2.0`,
`PRODID:-//SOEN342//Appointment Tracking System//EN`, `CALSCALE:GREGORIAN`; text is escaped (`\`, `;`, `,`, line breaks) and long lines are folded at 75
octets without cutting a UTF-8 character.

**Privacy.** No event contains a patient name, patient id, RAMQ/insurance number, birth date,
address, phone, e-mail, diagnosis, clinical reason, observation, treatment, follow-up text or note,
in any of the three modes. The SQL query reads no patient column, and `CalendarEvent` can only be
built from the appointment number, times, service, professional and location. File names are chosen
by the staff member; the program suggests no name containing a patient's identity.

**Files.** The name must end in `.ics`; a folder is refused; missing folders are created; an
existing file is replaced only after you answer `y`. The calendar is written to a temporary file in
the same folder and then moved into place, so a failure leaves no partial file and an existing file
unchanged.

**Database.** The export reads the database (not the program's memory) in one read transaction
(`BEGIN DEFERRED`), so appointments changed by another program are exported as stored. It changes
nothing: no status, log entry, waiting list, resource or number (the tests compare the database
file byte for byte).

**Gateway pattern.** `ats.calendar` is the Gateway to the external calendar format:
`CalendarGateway` (interface) and `IcsCalendarGateway` (implementation, with the `IcsWriter`
serializer). `Console` gives it a list of privacy-safe `CalendarEvent` values and a path; only the
Gateway knows iCalendar and the file system, and `Menu`, `Console` and the domain contain no iCal
text. The serializer is our own (about 150 lines of java.time and string code); the iCal4j library is
not used and no dependency was added. Another implementation (for example built on iCal4j) can be
plugged in with `Console.setCalendarGateway`. `CalendarEvent` and `CalendarExportSelection` are in
`ats.domain`, because the persistence layer builds and reads them and must not depend on the Gateway.

Diagrams: `Iteration-III/iCalendar/Class-View-iCalendar.puml` and
`Iteration-III/iCalendar/Sequence-Export-iCalendar.puml` (PNG next to them).

## Tests
`mvn clean test` runs 355 JUnit 5 tests on the real SQLite driver (no mock database). Every
test uses an in-memory database or a temporary file, never `data/ats.db`.

- `ats.persistence`: schema and triggers, transactions and savepoints, schema installer,
  mapper round trips, loading, seeding
- `ats.controller`: booking (including the date-range fix and two simultaneous bookings),
  make availability, CSV import/export, restart (identifiers continue after a restart),
  user roles, arrival, consultations, follow-up requests, clinical transactions, referrals (UC3 and
  external), referral bookings, pending appointment confirmation, waiting list placement,
  cancellation, telephone offers, rescheduling and resource management, and Register Patient
  (`RegisterPatientTest`: validation, roles, numbering after a restart and with two programs,
  the optional patient account, rollback of each insert, search and booking of the new patient),
  and Request Appointment (`RequestAppointmentTest`: roles, slot search and selection, referral and
  waiting list rules, no number used, held slot and resources, confirming the reserved slot without a
  second allocation, rejection, Back before and after a restart, two programs, rollback of each step,
  and the unchanged booking, cancellation, offers, iCal, overlap and requirement rules)
- `ats.ui`: the real program driven by scripted input, with restarts, `--reset`, `--user`, the
  consultation scenario, the referral and confirmation scenario, and the waiting list, offer,
  resource and reschedule scenario (`LifecycleConsoleTest`, three runs with restarts), and the
  iCal export (`CalendarConsoleTest`, three runs with restarts), option 19
  (`RegisterPatientConsoleTest`), and options 20 and 13 (`RequestAppointmentConsoleTest`)
- `ats.calendar`: the iCalendar text (structure, CRLF, UTC and daylight saving time, escaping,
  folding of UTF-8 text, empty calendar, stable UID) and the files (folders, `.ics` names, overwrite
  only when confirmed, no partial file after a failure)
- iCal export in `ats.controller` (`CalendarExportTest`): the three filters and their order, statuses,
  changes made by another program, confidential data in every mode, roles, no database change

## Business rules (OCL)
The six business rules of p03.iter3.pdf are written in OCL in
`Iteration-III/OCL/AppointmentTrackingSystem.ocl`. `Iteration-III/OCL/OCL-EXPLANATION.md` lists,
for each rule, the Java check, mapper check, SQLite CHECK or trigger, and transaction that
enforces it:
- start before end;
- referring professional;
- requested specialty or professional;
- within the professional's availability;
- no double-booked professional;
- no resource used beyond its quantity.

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
- **Waiting list, cancel, reschedule:** every status change is a conditional `UPDATE` from the
  status (and slot) this program expects, inside `BEGIN IMMEDIATE`, so a change made meanwhile by
  another program is refused instead of overwritten, and the data is reloaded. The schema keeps
  OFFERED with exactly one offered slot and SCHEDULED with exactly one appointment, and a slot can
  be offered to one entry only.
- **Resources:** a booking stores one `appointment_resources` row per required resource; capacity
  counts those rows of requested, confirmed and arrived appointments. A requirement change applies
  to bookings made after it; existing appointments are not given new allocations.
- **Activity log:** each successful change adds a log entry in the same transaction. Opening a
  clinical record and a denied attempt to open clinical information are logged too; other refused
  operations are reported on screen and not logged. The table is append-only.

## Limitations (not in this PoC yet)
- No real authentication (see Users and roles). Patient accounts are created only with option 19;
  the Clinic Administrator account comes only from the `--setup-clinic-admin` demo option.
- Register Patient does not check for a possible duplicate person (same name and birth date with no
  insurance number), and a registered patient's details cannot be changed in the console.
- Request Appointment: a patient cannot withdraw its own request (staff reject it); a requirement
  added after a request was submitted is not allocated to it (like a booking); the program has no
  notification, so a patient learns the decision from the clinic. A request for today that is still
  pending is not listed for arrival (option 6) or in the professional's day (option 8) until it is
  confirmed.
- Not implemented: Manage Healthcare
  Professionals and Manage Clinic Locations (they come from the starting data and the CSV import),
  no-show, setting a referral to COMPLETED or CANCELLED, View Activity Log (the log is stored but
  has no menu option). Prescriptions, payments and invoices are excluded from Iteration III.
- Partly implemented: View Clinical Record (option 9 shows one consultation, not the whole record);
  an existing availability cannot be changed or deleted.
- Updating or retiring a resource is not implemented: the schema has no retired status and the
  contracts define no such operation. A resource used by appointments or requirements is never
  deleted. A later version could add a `retired` column (excluded from new requirements and
  searches) and an update that checks the existing bookings like D-09.
- A new requirement is not applied to appointments booked before it (they keep their allocations).
- The slots freed by a cancellation or a reschedule and the "did not answer" calls are remembered per
  program session (until a user switch or exit); the schema has no column for them. After a restart a
  freed slot whose offer was declined or not answered can still be booked, but not offered again.
- iCal export: one start date and no end date; one file per export (no automatic subscription or
  upload); the referral type is derived from the issuing professional (no column); the clinic time
  zone is fixed (`America/Toronto`); times are written in UTC, so no VTIMEZONE block is needed.
- Two programs on the same database: each sees the other's changes only after a restart, but
  a booking is always checked against the database before it is saved.

## Packages
- `ats.domain`: domain classes and registries (including `ClinicalRecord`, `Consultation`,
  `Diagnosis`, `Role`, `Referral` with its draft life cycle, external physicians in
  `HealthcareProfessional`)
- `ats.controller`: Console (controller), ReferralWarning and CsvFile
- `ats.calendar`: the iCalendar Gateway (`CalendarGateway`, `IcsCalendarGateway`, `IcsWriter`,
  `CalendarExportException`)
- `ats.persistence`: Database, SchemaInstaller, mappers, DataLoader, Seeder
- `ats.ui`: Menu (console UI and start-up)
