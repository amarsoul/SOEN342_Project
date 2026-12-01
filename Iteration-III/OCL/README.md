# OCL Constraints (Iteration III)

This folder holds the "OCL constraints" deliverable of p03.iter3.pdf: the six business rules of the "Formal Specifications" section, written in OCL against the Iteration III design class diagram.

| File | Content |
|---|---|
| `AppointmentTrackingSystem.ocl` | **Authoritative.** The six invariants, `R1_` to `R6_`, and six helper definitions (`def:`) that they share |
| `OCL-EXPLANATION.md` | For each rule: the requirement, context, expression, meaning, navigation, lifecycle assumptions, examples, Java and SQLite enforcement, and known differences |
| `OCL-VALIDATION.md` | Parser and type check, name check against the DCD, a scenario matrix of 78 evaluations, and mutation tests |

## The six invariants

| # | Requirement (p03.iter3.pdf) | Context | Invariant |
|---|---|---|---|
| 1 | Every appointment must have a start time earlier than its end time. | `Appointment` | `R1_AppointmentStartsBeforeItEnds` |
| 2 | Every referral must identify a referring professional. | `Referral` | `R2_ReferralIdentifiesReferringProfessional` |
| 3 | Every referral must identify a requested specialty or professional. | `Referral` | `R3_ReferralIdentifiesRequestedSpecialtyOrProfessional` |
| 4 | A booked appointment must be within the availability period of the professional's schedule. | `Appointment` | `R4_BookedAppointmentWithinProfessionalAvailability` |
| 5 | A professional may not be double booked. | `HealthcareProfessional` | `R5_ProfessionalIsNotDoubleBooked` |
| 6 | No resources may be double booked. | `Resource` | `R6_ResourceIsNotDoubleBooked` |

## Reading notes

- All names come from `Class-diagram/Design-class-diagram.puml`. Dates and times are compared as ordered values.
- Intervals are half-open, so 09:00–09:30 and 09:30–10:00 do not overlap.
- Rules 1 and 3 have a stated lifecycle qualification. A pending follow-up request (CO12) has no slot and no times yet; a pending patient request (Request Appointment, CO41) holds its reserved slot and has its times, so Rule 1 compares them. A DRAFT referral is not yet complete and is never stored. `OCL-EXPLANATION.md` gives the literal reading and the difference.
- Rule 2 has no exception. Two public Java constructors can still build a referral without an issuer; this is documented, not hidden.
- Rule 6 checks the units actually in use at each moment. A resource with quantity 2 may serve two appointments at once.

## Validation

The file was parsed, type-checked and evaluated with Eclipse OCL 3.3.0 (classic, Ecore binding), using an Ecore model of the DCD subset that the rules use:
- 78 of 78 scenario results were as expected;
- 6 of 6 object-model mutations were detected;
- 12 of 12 OCL mutants were detected.

Details and limits are in `OCL-VALIDATION.md`. The evaluator and its logs are in the Task 9 review package; they are not part of the repository. In Task 12 only comments of the OCL file changed (the expressions are identical), and the same harness was run again with the same results.
