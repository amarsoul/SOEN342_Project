# SOEN342_Project
SOEN 342 project (fall 2026): **Appointment Tracking System**, Concordia University, Software Requirements and Deployment. Iteration III ("Deployment and OCL") is due Wednesday 2026-12-02 at 23:59.


## Team Members
Sofian Boutamo | 40313874 | GitHub: @amarsoul - Team Leader  
Karim Mellouk | 40315111 | GitHub: @KarimMellouk22  
Adam Othmani | 40287816 | GitHub: @Adamo03  


## Project Overview
This project documents the design and analysis of our system. The three critical use cases (UC1, UC2, UC3) cover booking appointments, recording consultations, and issuing referrals.

The Appointment Tracking System helps a clinic manage patients, healthcare professionals, their availability, appointments, consultations, referrals, waiting lists and shared resources. The repository holds:
- the requirements and analysis (use cases, SSDs, operation contracts, interaction diagrams);
- the design (design class diagram, system data model, OCL constraints);
- a working Java proof of concept that stores its data in SQLite.


## Iteration III

### Main features of the proof of concept
- Availability: import and export of CSV time slots, Make Availability (UC5) and Verify Availability (UC4).
- Patients: Register Patient (patient id, clinical record and an optional demo patient account), Search Patient.
- Appointments: Book Appointment (UC1) with referral, resource and waiting-list checks; Request Appointment (a patient account for itself, or staff for a patient: the slot is reserved and the request waits as REQUESTED, with no number); confirm or reject pending requests; cancel; reschedule; register patient arrival.
- Consultations (UC2): observations, diagnoses, treatment recommendations, follow-up requests and additional notes when the appointment is closed.
- Referrals: Issue Referral (UC3), record external referrals, and view a patient's referrals.
- Waiting list: placement, ranking and telephone offers of freed slots.
- Resources: pooled resources with quantities, service requirements, and capacity checks at booking time.
- iCalendar (.ics) export by professional, patient or referral type, through a Gateway, with no confidential data.
- Persistence: SQLite through Data Mappers. Every change is saved in one transaction, and the data is still there after a restart.
- Role checks for Administrative Staff, the Clinic Administrator and Healthcare Professionals, and an append-only activity log.

Payments, invoices, prescriptions and transfers to RAMQ or pharmacies are excluded from Iteration III (p03.iter3.pdf).

### Technology
Java 17, Maven, SQLite (JDBC driver `org.xerial:sqlite-jdbc`) and JUnit 5. The source code is in `PoC/src`, the tests in `PoC/test`, and the database schema in `PoC/resources/schema.sql`.

### Build, run and test
From the `PoC` folder:

    mvn clean test                                   # 355 JUnit tests
    mvn package                                      # builds target/ats.jar
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db

`PoC/README.md` explains:
- the launch options (`--db`, `--today`, `--user`, `--reset`, `--setup-clinic-admin`);
- the demo accounts and the menu options 1 to 20;
- each workflow, persistence and privacy.

### Final Iteration III artifacts

| Deliverable (p03.iter3.pdf) | Location |
|---|---|
| Updated use case diagram | `Iteration-III/UML/Use-Case-Diagram-Iteration-III.png` (`.puml` source) |
| Updated UML class diagram | `Class-diagram/Design-class-diagram.png` (six views in `Class-diagram/Views/DCD-*-Iteration-III`) |
| System data model in UML | `Iteration-III/UML/System-Data-Model-Iteration-III.png` |
| iCalendar export: class view and sequence diagram | `Iteration-III/iCalendar/Class-View-iCalendar.png`, `Iteration-III/iCalendar/Sequence-Export-iCalendar.png` |
| The six OCL constraints | `Iteration-III/OCL/AppointmentTrackingSystem.ocl`, explained in `Iteration-III/OCL/OCL-EXPLANATION.md` and validated in `Iteration-III/OCL/OCL-VALIDATION.md` |
| Final code with README | `PoC/` and `PoC/README.md` |

Other documents:
- Overview, use case traceability and data model decisions: `Iteration-III/UML/README.md`.
- Submission checklist: `Iteration-III/SUBMISSION-CHECKLIST.md`.
- Earlier artifacts, kept up to date: `use-cases.md`, `System-sequence-diagrams/` (SSDs, `Operation-contracts.md` with contracts CO1 to CO64, `System-operations.md` with the inventory of every system operation), `Interaction-diagrams/` (Iteration III designs in `Interaction-diagrams/Iteration-III/`), and `Class-diagram/README.md`. Iteration II versions are marked HISTORICAL or SUPERSEDED.

### Limitations
- `--user` and menu option 10 only select a demo account. There is no password authentication.
- Specified use cases that are not implemented: Manage Healthcare Professionals, Manage Clinic Locations, View Activity Log (the log is stored but has no menu option), and marking a no-show. Professionals and slots come from the CSV import or Make Availability; patients come from the starting data or Register Patient (option 19). A patient's Request Appointment is option 20; a patient account is chosen with `--user` (demo account selector, not authentication).
- Partly implemented: View Clinical Record (one consultation at a time), Manage Predefined Resources (add and view, no update or retire), and Manage Professional Schedule (no change or deletion of an existing availability).
- The full list, with menu options, is in `Iteration-III/UML/README.md`; the differences between the OCL rules and the code are in `Iteration-III/OCL/OCL-EXPLANATION.md`.
