# SOEN342_Project

## Team Members
Sofian Boutamo | 40313874 | GitHub: @amarsoul - Team Leader  
Karim Mellouk | 40315111 | GitHub: @KarimMellouk22  
Adam Othmani | 40287816 | GitHub: @Adamo03  


## Project Overview
The Appointment Tracking System helps a clinic manage patients, healthcare professionals and their availability, appointments, consultations, referrals, waiting lists and shared resources. It is a command-line Java application that stores its data in SQLite.

The five critical use cases are:
- **UC1 Book Appointment:** staff find a free slot that fits the service, the referral rules and the resources, and book it for a patient.
- **UC2 Record Consultation:** the professional records observations, diagnoses, treatment recommendations and follow-up needs, and closes the appointment with optional additional notes.
- **UC3 Issue Referral:** a professional refers a patient to a specialty or to another professional.
- **UC4 Verify Availability:** staff search for available appointment slots while respecting scheduling and resource constraints.
- **UC5 Make Availability:** staff create professional availability for selected dates and times.

UC1–UC3 were introduced in Iteration I, and UC4–UC5 were added as critical use cases in Iteration II.

The system also supports CSV import and export of time slots, patient search, external referrals, role checks for each kind of user and an append-only activity log.

The repository holds the requirements and analysis (use cases, SSDs, operation contracts, interaction diagrams), the design (design class diagram, system data model, OCL constraints) and the working Java implementation in `PoC/`.


## Iteration III

### What Iteration III adds
- **SQLite persistence.** Data Mappers save every change in one transaction, so appointments and records are kept between sessions.
- **iCalendar export.** Staff export booked appointments by professional, patient or referral type to an `.ics` file. A Gateway separates the calendar format from the domain logic, and no confidential data is exported.
- **Updated UML.** Use case diagram, design class diagram with six focused views, system data model, and the export sequence diagram.
- **Six OCL constraints** for the business rules that UML cannot express.
- **More of the use cases implemented:** patient registration, appointment requests that reserve a slot until staff confirm or reject them, arrival, reschedule, cancellation, waiting-list offers and resource capacity.

Payments, invoices, prescriptions and transfers to RAMQ or pharmacies are excluded from the Iteration III scope.

### Build, run and test
Java 17, Maven, SQLite (`org.xerial:sqlite-jdbc`) and JUnit 5. From the `PoC` folder:

    mvn clean test                                   # 355 JUnit tests
    mvn package                                      # builds target/ats.jar
    java -jar target/ats.jar --today 2026-11-30 --db data/ats.db

`PoC/README.md` explains the launch options, the demo accounts, the menu options 1 to 20 and each workflow.

### Required deliverables

| Deliverable | Location |
|---|---|
| Updated use case diagram | `Iteration-III/UML/Use-Case-Diagram-Iteration-III.png` (`.puml` source) |
| Updated UML class diagram | `Class-diagram/Design-class-diagram.png`, with six views in `Class-diagram/Views/DCD-*-Iteration-III` |
| System data model in UML | `Iteration-III/UML/System-Data-Model-Iteration-III.png` |
| Sequence diagram of the iCalendar export | `Iteration-III/iCalendar/Sequence-Export-iCalendar.png` (class view: `Class-View-iCalendar.png`) |
| The six OCL constraints | `Iteration-III/OCL/AppointmentTrackingSystem.ocl` |
| Final code with README | `PoC/` and `PoC/README.md` |


## Where to start
1. This README.
2. `PoC/README.md`: how to run the program and what each menu option does.
3. The focused class diagram views in `Class-diagram/Views/`, starting with `DCD-Appointments-Iteration-III` and `DCD-Persistence-Gateway-Iteration-III`.
4. The full design class diagram, `Class-diagram/Design-class-diagram.png` (74 classes), with `Class-diagram/README.md`.
5. The other diagrams and the contracts: `Iteration-III/UML/README.md` (use case traceability and data model), `System-sequence-diagrams/` (SSDs, `Operation-contracts.md` with CO1 to CO64, `System-operations.md`) and `Interaction-diagrams/`.
6. The OCL documentation: `Iteration-III/OCL/README.md`, then `OCL-EXPLANATION.md`.

Also: `use-cases.md` (all use cases), `Iteration-III/SUBMISSION-CHECKLIST.md` (deliverables and checks), and the Iteration II diagrams, kept as history in `Iteration-II/` (domain model and use case diagram) and `Class-diagram/Iteration-II/`.


## Limitations
- `--user` and menu option 10 only select a demo account; there is no password authentication.
- Not implemented: Manage Healthcare Professionals, Manage Clinic Locations, View Activity Log (the log is stored but has no menu option), and marking a no-show. Professionals and slots come from the CSV import or Make Availability.
- Partly implemented: View Clinical Record (one consultation at a time), Manage Predefined Resources (add and view, no update or retire), and Manage Professional Schedule (no change or deletion of an existing availability).
- The full list is in `Iteration-III/UML/README.md`; the differences between the OCL rules and the code are in `Iteration-III/OCL/OCL-EXPLANATION.md`.

## Demo video (Iteration 4)
https://drive.google.com/file/d/15l_4IYrtTdDkYsMSkMncVH5I1hHdofBH/view?usp=drive_link
