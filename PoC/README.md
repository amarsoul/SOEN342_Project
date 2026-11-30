# PoC - Appointment Tracking System

Console PoC of the Appointment Tracking System. Since Iteration 3 the data is saved in a
SQLite database, so everything you create is still there when you start the program again.

It covers the 5 main features:
1. Import availability from CSV
2. Export availability to CSV
3. Search availability (UC4)
4. Make availability (UC5)
5. Book an appointment (UC1)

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
| `--reset` | deletes the selected database file, after you type `yes`, and starts a new one |

Examples:

    java -jar target/ats.jar --db data/ats.db
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db
    java -jar target/ats.jar --today 2026-11-17 --db /tmp/demo.db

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

## Tests
`mvn clean test` runs 110 JUnit 5 tests on the real SQLite driver (no mock database). Every
test uses an in-memory database or a temporary file, never `data/ats.db`.

- `ats.persistence`: schema and triggers, transactions and savepoints, schema installer,
  mapper round trips, loading, seeding
- `ats.controller`: booking (including the date-range fix and two simultaneous bookings),
  make availability, CSV import/export, restart (identifiers continue after a restart)
- `ats.ui`: the real program driven by scripted input, with restarts and `--reset`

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
- **Activity log:** each successful change adds a log entry in the same transaction. The table
  is append-only (no update or delete).

## Limitations (not in this PoC yet)
- Log in and roles: the program always works as the seeded `admin` account.
- UC2 (cancel / reschedule), UC3 (waiting list), resource menus, referral entry, arrival,
  additional notes and the iCal export are designed but not implemented in the console.
  Rows for these tables (for example consultations or waiting-list entries) are kept untouched.
- Resource requirements are not editable; when a menu to raise a requirement is added it must
  check the existing bookings (D-09).
- Two programs on the same database: each sees the other's changes only after a restart, but
  a booking is always checked against the database before it is saved.

## Packages
- `ats.domain`: domain classes and registries
- `ats.controller`: Console (controller) and CsvFile
- `ats.persistence`: Database, SchemaInstaller, mappers, DataLoader, Seeder
- `ats.ui`: Menu (console UI and start-up)
