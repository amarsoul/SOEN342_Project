# Iteration III Submission Checklist

**Assignment:** p03.iter3.pdf, "Deployment and OCL". Due Wednesday 2026-12-02 at 23:59, on Git, with a tag on the final commit.

**Status values:**
- **Complete:** the artifact is in the repository.
- **Verified:** a check was run and passed. The check is named in the last column.
- **Incomplete:** something required is missing.
- **N/A:** the item does not apply.

The checks were last run on 2026-12-01 in the final audit (Task 13), on `79679b4` (Task 12, pushed; the same tree as `origin/main`). Task 13 changed documentation only: this checklist and one sentence of `PoC/README.md` (no Java, test, Maven, schema, UML, OCL or contract change).

## Deliverables (p03.iter3.pdf, page 4)

| # | Deliverable | Repository path | Status | Check |
|---|---|---|---|---|
| 1 | Updated use case diagram | `Iteration-III/UML/Use-Case-Diagram-Iteration-III.puml` and `.png` | Complete, Verified | PlantUML syntax check; rendered PNG identical to the stored one; structure check (37 use cases, 4 actors, include/extend directions, no excluded use case) |
| 2 | Updated UML class diagram | `Class-diagram/Design-class-diagram.puml` and `.png`, views in `Class-diagram/Views/DCD-*-Iteration-III` | Complete, Verified | Updated in Task 12 for Register Patient and Request Appointment. Checked against the compiled Java (`javap`, 355-test build): 74 boxes, 223 operations, 157 attributes and 75 role names match; 45 of 45 required Task 10–11 members present. The diagram and its 6 views pass. The Gateway is `CalendarGateway` / `IcsCalendarGateway`. |
| 3 | System data model in UML | `Iteration-III/UML/System-Data-Model-Iteration-III.puml` and `.png` | Complete, Verified | Checked again in Task 12 against `schema.sql`: 23/23 tables, 46/46 foreign keys, 11/11 triggers named, 17 named indexes; unchanged (no `slotReserved` column, no table for controller state) |
| 4 | Sequence diagram of the sample export (iCalendar) | `Iteration-III/iCalendar/Sequence-Export-iCalendar.puml` and `.png` (class view: `Class-View-iCalendar`) | Complete, Verified | Checked against the Task 7 code in Task 8 (Java unchanged since); render identical |
| 5 | OCL constraints | `Iteration-III/OCL/AppointmentTrackingSystem.ocl`, `OCL-EXPLANATION.md`, `OCL-VALIDATION.md` | Complete, Verified | Six invariants. Task 12 corrected comments only (two kinds of pending request); expressions identical. Eclipse OCL 3.3.0 re-run: no parse or type error, 78/78 scenarios as expected, 6/6 model mutations and 12/12 OCL mutants detected. All 33 names match the updated DCD. |
| 6 | Final project code with README | `PoC/` (`pom.xml`, `src/`, `test/`, `resources/schema.sql`, `data/availability.csv`), `PoC/README.md`, root `README.md` | Complete, Verified | `mvn clean test` and `mvn package` on JDK 17 (355 tests); `mvn clean package` on JDK 21 from a fresh copy (355 tests); jar smoke test |

## Earlier artifacts ("previous diagrams correct and up to date")

| Item | Status | Check |
|---|---|---|
| SSDs: the UC2 SSD for Iteration III (treatment recommendations optional, `endConsultation(additionalNotes)`) and the iCalendar SSD | Verified | Source read; render identical (Task 9) |
| SSDs added in Task 12: `SSD-Register-Patient-Iteration-III`, `SSD-Request-Appointment-Iteration-III`, `SSD-Confirm-Pending-Iteration-III` | Complete, Verified | PlantUML syntax check, rendered and inspected; black box (no mapper or internal object); operation names match `Console` |
| Operation contracts: CO11 marked superseded; CO13 is `endConsultation(additionalNotes)`; CO1 to CO36 unchanged | Verified | Text compared with the previous version: identical apart from the opening paragraph (*u* is the selected demo account, not an authenticated user) |
| Operation contracts for the operations added in Iteration III: CO37 to CO64 (Register Patient, Request Appointment, Confirm Pending for both kinds of request, arrival, external referral, referral view, reschedule, iCalendar export, demo accounts, view consultation) | Complete, Verified | Written from the Java code; every contract maps to a public `Console` method (`javap`) called by at least one JUnit file (`Contract-Traceability-Iteration-III.md`). `System-operations.md` lists every operation with its contract; updateResource and retireResource are marked not implemented |
| Interaction diagrams: Iteration II design with a status note; CO11 superseded; CO13 Iteration III version; Task 12: `Interaction-diagrams/Iteration-III/` Register-Patient-Transaction (CO37), Submit-Appointment-Request (CO41), Confirm-Reserved-Request (CO48, same row updated, no allocation inserted again) | Complete | The 17 unchanged Iteration II diagrams render a few pixels wider with PlantUML 1.2020.02 than the stored PNGs, which were made with another version. Two were compared side by side and have the same content. |
| Historical Iteration II class diagram and views marked HISTORICAL | Verified | Titles checked |
| No prescription or billing class or use case in an active Iteration III diagram | Verified | Search of the active diagrams: none (one comment in the UC2 SSD says the prescription loop was removed) |
| `use-cases.md`: exclusions marked; iCal export use case added | Verified | Text checked |
| Iteration II domain model PNG still shows prescriptions and billing | N/A | Iteration II artifact kept as it was; no Iteration III domain model is asked for |

## Build, tests and runtime

| Item | Status | Check |
|---|---|---|
| JUnit suite | Verified | 355 tests, 0 failures, 0 errors, 0 skipped. JDK 17.0.21.1, Maven 3.9.11; no test changed in Task 12 |
| `mvn package` builds `target/ats.jar` | Verified | JDK 17 |
| Build from a fresh copy (no `.git`, `target`, classes or databases) | Verified | JDK 21.0.13.1, `mvn clean package`, 355 tests |
| Runtime smoke test of `ats.jar` on new temporary databases (synthetic data) | Verified | Task 12: 3 runs on a new temporary database, all exit status 0: CSV import, Register Patient with a demo patient account, the patient's request (option 20), staff confirmation of the reserved slot (option 13). Task 9 (on the Task 9 code): 8 runs, all exit status 0. Covered: CSV import and Make Availability, booking, arrival, UC3 referral, UC2 consultation and follow-up, referral booking, external referral, pending confirmation, cancel, waiting list and offers, resource capacity refusal, reschedule, iCal export (3 modes, and a refusal for a professional), restarts. |
| SQLite after the smoke test | Verified | Task 12 database: `integrity_check` ok, no `foreign_key_check` rows, 23 tables, 11 triggers, 17 named indexes, `user_version` 1, no `slotReserved` column; the request became A00001 on the same row and slot |
| Stored data against the six rules | Verified | Task 12: no violation in the database after the patient request was stored (REQUESTED, no number, slot S0010) and after its confirmation (A00001). Task 9: no violation in its two smoke databases |
| Exported `.ics` files | Verified (Task 9; the export code is unchanged since) | CRLF line ends, VCALENDAR/VEVENT structure, lines of at most 75 octets, no patient name, id, RAMQ number or clinical text |

## UML files

| Item | Status | Check |
|---|---|---|
| Every `.puml` has valid syntax | Verified | 45 of 45 (37 before Task 12, 8 added: 2 DCD views, 3 SSDs, 3 interaction diagrams; PlantUML 1.2020.02) |
| Every `.puml` has its PNG | Verified | 45 of 45. Task 12 rendered only the 13 PNGs of changed or new sources (the DCD, its 6 views, 3 SSDs, 3 interaction diagrams) and inspected them; unchanged historical PNGs were not regenerated |
| OCL names match the final DCD | Verified | 33 of 33 |
| No class, attribute or association added for the OCL | Verified | The Task 12 DCD changes come from the Java code (Tasks 10–11), not from the OCL |

## Git

| Item | Status | Note |
|---|---|---|
| Branch and commit | Verified | `origin/main` at `79679b4` (Task 12). Task 9 (`a0b002e`), Task 10 (`4eb4769`), Task 11 (`d31e5b5`) and Task 12 (`79679b4`) are committed and pushed |
| Tag `iteration-2` | Verified | Annotated; points to `691ef4e` locally and on `origin` |
| Tag `iteration-3` | **Incomplete** | Not created yet (only `iteration-2` exists, locally and on `origin`). Create it on the final pushed commit, the one that contains the Task 13 corrections. Check the exact tag name the TAs expect. |
| Task 12 changes committed and pushed | Verified | `79679b4` contains exactly the 39 Task 12 files |
| Task 13 corrections (this file, `PoC/README.md`) committed and pushed | **Incomplete** | Left for the team |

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

1. p03.iter3.pdf says the project is "expected to be fully functional". The use cases above that are not implemented may cost marks. Register Patient (Task 10, option 19) and a patient's Request Appointment (Task 11, option 20) are implemented and, since Task 12, shown in the design class diagram, SSDs, contracts (CO37 to CO50) and the OCL wording.
2. A stored patient request has no number, so it cannot be cancelled with Cancel Appointment; staff can only reject it (documented, not changed).
3. The `iteration-3` tag must point to the final pushed commit that includes the Task 12 files and the Task 13 corrections.
