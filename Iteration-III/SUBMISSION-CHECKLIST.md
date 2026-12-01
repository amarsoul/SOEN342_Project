# Iteration III Submission Checklist

**Assignment:** p03.iter3.pdf, "Deployment and OCL". Due Wednesday 2026-12-02 at 23:59, on Git, with a tag on the final commit.

**Status values:**
- **Complete:** the artifact is in the repository.
- **Verified:** a check was run and passed. The check is named in the last column.
- **Incomplete:** something required is missing.
- **N/A:** the item does not apply.

The checks were run on 2026-12-01, on branch `main` at `7732e89` plus the uncommitted Task 9 changes (OCL and documentation only).

## Deliverables (p03.iter3.pdf, page 4)

| # | Deliverable | Repository path | Status | Check |
|---|---|---|---|---|
| 1 | Updated use case diagram | `Iteration-III/UML/Use-Case-Diagram-Iteration-III.puml` and `.png` | Complete, Verified | PlantUML syntax check; rendered PNG identical to the stored one; structure check (37 use cases, 4 actors, include/extend directions, no excluded use case) |
| 2 | Updated UML class diagram | `Class-diagram/Design-class-diagram.puml` and `.png`, views in `Class-diagram/Views/DCD-*-Iteration-III` | Complete, Verified | Checked against the compiled Java: 188 operations, 135 attributes and 75 role names match. The diagram and its 4 views pass; renders are identical. The Gateway is `CalendarGateway` / `IcsCalendarGateway`. |
| 3 | System data model in UML | `Iteration-III/UML/System-Data-Model-Iteration-III.puml` and `.png` | Complete, Verified | Checked against `schema.sql`: 23/23 tables, 46/46 foreign keys, 11/11 triggers named; render identical |
| 4 | Sequence diagram of the sample export (iCalendar) | `Iteration-III/iCalendar/Sequence-Export-iCalendar.puml` and `.png` (class view: `Class-View-iCalendar`) | Complete, Verified | Checked against the Task 7 code in Task 8 (Java unchanged since); render identical |
| 5 | OCL constraints | `Iteration-III/OCL/AppointmentTrackingSystem.ocl`, `OCL-EXPLANATION.md`, `OCL-VALIDATION.md` | Complete, Verified | Six invariants. Eclipse OCL 3.3.0: no parse or type error, 78/78 scenarios as expected, 12/12 OCL mutants detected. All 33 names match the DCD. |
| 6 | Final project code with README | `PoC/` (`pom.xml`, `src/`, `test/`, `resources/schema.sql`, `data/availability.csv`), `PoC/README.md`, root `README.md` | Complete, Verified | `mvn clean test` and `mvn package` on JDK 17; `mvn clean package` on JDK 21 from a fresh copy; jar smoke test |

## Earlier artifacts ("previous diagrams correct and up to date")

| Item | Status | Check |
|---|---|---|
| SSDs: the UC2 SSD for Iteration III (treatment recommendations optional, `endConsultation(additionalNotes)`) and the iCalendar SSD | Verified | Source read; render identical |
| Operation contracts: CO11 marked superseded; CO13 is `endConsultation(additionalNotes)`; Iteration III operations listed | Verified | Text checked |
| Operation contracts for the operations added in Iteration III (arrival, pending confirmation, external referral, reschedule, iCal export, accounts) | **Incomplete** | Listed as "implemented, no contract yet" |
| Interaction diagrams: Iteration II design with a status note; CO11 superseded; CO13 Iteration III version | Complete | The 17 unchanged Iteration II diagrams render a few pixels wider with PlantUML 1.2020.02 than the stored PNGs, which were made with another version. Two were compared side by side and have the same content. |
| Historical Iteration II class diagram and views marked HISTORICAL | Verified | Titles checked |
| No prescription or billing class or use case in an active Iteration III diagram | Verified | Search of the active diagrams: none (one comment in the UC2 SSD says the prescription loop was removed) |
| `use-cases.md`: exclusions marked; iCal export use case added | Verified | Text checked |
| Iteration II domain model PNG still shows prescriptions and billing | N/A | Iteration II artifact kept as it was; no Iteration III domain model is asked for |

## Build, tests and runtime

| Item | Status | Check |
|---|---|---|
| JUnit suite | Verified | 284 tests, 0 failures, 0 errors, 0 skipped. JDK 17.0.21.1, Maven 3.9.11; no test changed |
| `mvn package` builds `target/ats.jar` | Verified | JDK 17 |
| Build from a fresh copy (no `.git`, `target`, classes or databases) | Verified | JDK 21.0.13.1, `mvn clean package`, 284 tests |
| Runtime smoke test of `ats.jar` on new temporary databases (synthetic data) | Verified | 8 runs, all exit status 0. Covered: CSV import and Make Availability, booking, arrival, UC3 referral, UC2 consultation and follow-up, referral booking, external referral, pending confirmation, cancel, waiting list and offers, resource capacity refusal, reschedule, iCal export (3 modes, and a refusal for a professional), restarts. |
| SQLite after the smoke test | Verified | `integrity_check` ok and no `foreign_key_check` rows on both databases; 23 tables, 11 triggers, 17 named indexes, `user_version` 1 |
| Stored data against the six rules | Verified | A separate Python check found no violation in the two smoke databases |
| Exported `.ics` files | Verified | CRLF line ends, VCALENDAR/VEVENT structure, lines of at most 75 octets, no patient name, id, RAMQ number or clinical text |

## UML files

| Item | Status | Check |
|---|---|---|
| Every tracked `.puml` has valid syntax | Verified | 37 of 37 (PlantUML 1.2020.02) |
| Every tracked `.puml` has its PNG | Verified | 37 of 37 render. 20 renders are identical to the stored PNG; the other 17 are the Iteration II interaction diagrams (see above). |
| OCL names match the final DCD | Verified | 33 of 33 |
| No class, attribute or association added for the OCL | Verified | No diagram changed in Task 9 |

## Git

| Item | Status | Note |
|---|---|---|
| Branch and commit | Verified | `main` at `7732e89`, up to date with `origin/main` before the Task 9 changes |
| Tag `iteration-2` | Verified | Annotated; points to `691ef4e` locally and on `origin` |
| Tag `iteration-3` | **Incomplete** | Not created yet. Create it after the Task 9 commit is pushed (commands in the Task 9 review report). Check the exact tag name the TAs expect. |
| Task 9 changes committed and pushed | **Incomplete** | Left for the team |

## Implementation limitations (documented in the READMEs)

- Not implemented:
  - Manage Healthcare Professionals;
  - Manage Clinic Locations;
  - View Activity Log (the log is stored);
  - mark No-show.
- Partial:
  - View Clinical Record (one consultation at a time);
  - Manage Predefined Resources (no update or retire);
  - Manage Professional Schedule (no change or deletion of an availability);
  - Log In (demo account selector, no password).
- An unused public `Referral` constructor can create a referral without a referring professional. OCL rule 2 is not weakened for it.

## Remaining risks

1. p03.iter3.pdf says the project is "expected to be fully functional". The use cases above that are not implemented may cost marks. Register Patient was added in Task 10 (menu option 19) and a patient's Request Appointment in Task 11 (menu option 20, 355 tests); the design class diagram, SSDs, contracts and OCL do not show their new operations yet (planned for the next task). OCL rule 1 still describes a pending request as having no times, which is true only of follow-up requests.
2. Contracts are missing for the operations added in Iteration III.
3. The `iteration-3` tag must point to the final pushed commit that includes the Task 9 files.
