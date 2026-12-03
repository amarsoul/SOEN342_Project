# OCL Constraints: Validation (Iteration III)

This file records how `AppointmentTrackingSystem.ocl` was checked: parsing and type checking, a name check against the design class diagram, evaluation on positive and negative object models, and mutation tests. The scripts and the full logs are kept outside the repository, with the review material.

**Second run (2026-12-01).** After Register Patient and Request Appointment were added, only comments in the OCL file changed: the six invariants and six helper definitions are character for character the same (every non-comment line compared). The design class diagram gained the Register Patient and Request Appointment members. The same validation was run again on the updated files: 12 constraints parsed with no parse or type error, 78 of 78 scenario results as expected, 6 of 6 object-model mutations and 12 of 12 OCL mutants detected, and 33 of 33 names found in the updated DCD. The logs are kept outside the repository.

## 1. Method

| Check | Tool | Result |
|---|---|---|
| Parse and type check of the whole file | Eclipse OCL 3.3.0 (classic, Ecore binding), from Maven Central | 12 constraints parsed (6 invariants, 6 helper definitions); no parse or type error |
| Names against the DCD | Script: every class, attribute, association end, operation and literal used in the file is looked up in `Class-diagram/Design-class-diagram.puml` | 33 of 33 names found with the right owner; no unknown name; no `HealthcareProfessional.appointments` end exists, and none is used |
| Evaluation | Eclipse OCL evaluator on small object models (the scenarios below) | 78 of 78 results as expected |
| Mutation of the object models | 6 deliberate violations applied to a valid fixture, then restored | 6 of 6 detected by the intended rule; fixture valid before and after |
| Mutation of the OCL | 12 weakened copies of the OCL file (the submitted file is not changed) | 12 of 12 detected by the scenarios |

**How the evaluator was set up.**
- The six rules navigate part of the DCD, and that part was entered as an Ecore model with exactly the DCD's names: `Appointment`, `TimeSlot`, `Availability`, `SlotPeriod`, `HealthcareProfessional`, `MedicalSpecialty`, `Referral`, `ServiceType`, `ResourceRequirement`, `Resource`, `AppointmentStatus`, `ReferralStatus`, `Repetition`. The multiplicities and the two-way ends are the DCD's.
- `LocalDate` is represented by its day number and `LocalTime` by its minutes since midnight, as the file's header states. Eclipse OCL has no ordering on `java.time` types: a first attempt with them failed with "Cannot find operation (<(LocalTime))".
- The DCD query `Availability::computeSlotPeriods()` is bound to a copy of the Java algorithm of `ats.domain.Availability.computeSlotPeriods`.

**Limits of this evidence.**
- The Ecore model is a hand translation of the DCD subset, not generated from the Java classes.
- The scenarios are object models built for the test, not the application's running objects. The links between the rules and the running program are the Java checks and SQLite constraints listed in `OCL-EXPLANATION.md` (part H of each rule). Those checks are covered by the JUnit tests (284 at the first OCL validation, 355 after Register Patient and Request Appointment were added).

## 2. Scenario matrix

Each row is one evaluation of the named invariant on one object. "Pass" means the invariant evaluates to true and "fail" means it evaluates to false. Rows marked L or N evaluate a comparison expression that is not part of the submission: the literal, unconditional reading of a rule (L), or a naive resource sum (N).

**Which pending request each scenario models.** A "pending request, no date or times" (1.4, 4.11, 5.13 and the fixture's pending request) is a follow-up request of CO12. A "REQUESTED holding a slot" (4.12, 5.9, 6.14) has the same attribute values as a submitted patient request of Request Appointment (CO41): status REQUESTED, no number, a slot, a professional, a date and times. The scenario labels, written before Request Appointment existed, name the UC1 case; the evaluated objects cover both.

### Rule 1, `R1_AppointmentStartsBeforeItEnds` (context Appointment)

| # | Scenario | Expected | Result |
|---|---|---|---|
| 1.1 | 09:00–09:30, CONFIRMED | pass | pass |
| 1.2 | 10:00–10:00 (zero length) | fail | fail |
| 1.3 | 11:00–10:00 (reversed) | fail | fail |
| 1.4 | Pending request, no date or times | pass | pass |
| 1.4L | Same, literal `self.startTime < self.endTime` | not satisfied | invalid |
| 1.5 | CONFIRMED without times | fail | fail |
| 1.6 | Start 09:00, no end | fail | fail |
| 1.7 | CANCELLED, history 09:00–09:30 | pass | pass |
| 1.8 | COMPLETED 23:30–23:59 | pass | pass |

### Rule 2, `R2_ReferralIdentifiesReferringProfessional` (context Referral)

| # | Scenario | Expected | Result |
|---|---|---|---|
| 2.1 | Internal referral (UC3), OPEN, issued by HP1 | pass | pass |
| 2.2 | External referral, OPEN, issued by an external physician | pass | pass |
| 2.3 | DRAFT (CO14) with an issuer | pass | pass |
| 2.4 | OPEN without an issuer (legacy constructor) | fail | fail |
| 2.5 | DRAFT without an issuer | fail | fail |
| 2.6 | SCHEDULED, issued by HP1 | pass | pass |

### Rule 3, `R3_ReferralIdentifiesRequestedSpecialtyOrProfessional` (context Referral)

| # | Scenario | Expected | Result |
|---|---|---|---|
| 3.1 | OPEN, specialty only | pass | pass |
| 3.2 | OPEN, professional only | pass | pass |
| 3.3 | OPEN, specialty and professional | pass | pass |
| 3.4 | OPEN, neither | fail | fail |
| 3.5 | SCHEDULED, neither | fail | fail |
| 3.6 | CANCELLED, neither | fail | fail |
| 3.7 | DRAFT just created by CO14, neither | pass | pass |
| 3.7L | Same, literal form without the DRAFT guard | fail | fail |
| 3.8 | DRAFT after CO15, specialty only | pass | pass |

### Rule 4, `R4_BookedAppointmentWithinProfessionalAvailability` (context Appointment)

Fixture: HP1 has a weekly availability on Monday and Wednesday, from 2026-12-07 to 2026-12-18, 09:00–12:00, with 30-minute slots. HP1 also has a weekly availability on Friday, 13:00–15:00, with 60-minute slots.

| # | Scenario | Expected | Result |
|---|---|---|---|
| 4.1 | CONFIRMED, exactly its generated slot (Mon 09:00–09:30) | pass | pass |
| 4.2 | CONFIRMED 13:10–13:40 inside slot 13:00–14:00 | pass | pass |
| 4.3 | Starts 08:45, before its slot and the availability | fail | fail |
| 4.4 | Slot 08:30–09:00 linked to an availability that starts at 09:00 | fail | fail |
| 4.5 | Slot 11:30–12:30, ends after the availability (12:00) | fail | fail |
| 4.6 | HP2's appointment in HP1's slot | fail | fail |
| 4.7 | Slot on a Tuesday, availability on Monday and Wednesday only | fail | fail |
| 4.8 | Slot on Monday 2026-12-21, after the availability's range | fail | fail |
| 4.9 | CONFIRMED in an imported CSV slot (no Availability) | pass | pass |
| 4.10 | Imported slot 16:00–16:30, appointment ends 16:45 | fail | fail |
| 4.11 | Pending REQUESTED, no slot | pass | pass |
| 4.12 | REQUESTED holding a valid slot (UC1 before CO5) | pass | pass |
| 4.13 | ARRIVED in its slot | pass | pass |
| 4.14 | COMPLETED in its slot | pass | pass |
| 4.15 | NO_SHOW in its slot | pass | pass |
| 4.16 | CONFIRMED with no slot | fail | fail |
| 4.17 | CANCELLED, slot released, times kept | pass | pass |
| 4.18 | HP1 slot generated by HP2's availability | fail | fail |

### Rule 5, `R5_ProfessionalIsNotDoubleBooked` (context HealthcareProfessional)

In cases 5.1–5.10 the two appointments are in two different slots, so a "same slot" test alone could not find the overlap.

| # | Appointment A | Appointment B | Expected | Result |
|---|---|---|---|---|
| 5.1 | 09:00–09:30 | 09:30–10:00 | pass | pass |
| 5.2 | 09:00–09:30 | 09:15–09:45 | fail | fail |
| 5.3 | 09:00–10:00 | 09:00–10:00 | fail | fail |
| 5.4 | 09:00–10:00 | 10:00–11:00 (ARRIVED) | pass | pass |
| 5.5 | Dec 1, 09:00–10:00 | Dec 2, 09:00–10:00 | pass | pass |
| 5.6 | 09:00–10:00 | 09:15–09:30 | fail | fail |
| 5.7 | 09:00–10:00 | 09:00–10:00 CANCELLED | pass | pass |
| 5.8 | COMPLETED 09:00–10:00 | 09:30–10:00 | fail | fail |
| 5.9 | REQUESTED holding 09:00–09:30 | 09:00–09:30 | fail | fail |
| 5.10 | NO_SHOW 09:00–09:30 | ARRIVED 09:15–09:45 | fail | fail |
| 5.11 | A single booking (never conflicts with itself) | | pass | pass |
| 5.12 | Same time, two different professionals | | pass | pass |
| 5.13 | Plus an unscheduled pending request | | pass | pass |

### Rule 6, `R6_ResourceIsNotDoubleBooked` (context Resource)

All appointments are on 2026-12-07 unless the scenario says otherwise. Each appointment's service requires the stated number of units.

| # | Scenario | Expected | Result |
|---|---|---|---|
| 6.1 | Quantity 1, one active booking | pass | pass |
| 6.2 | Quantity 1, two overlapping active bookings | fail | fail |
| 6.3 | Quantity 2, two overlapping, 1 each | pass | pass |
| 6.4 | Quantity 2, three overlapping, 1 each | fail | fail |
| 6.5 | Quantity 3, overlapping, needing 2 and 2 | fail | fail |
| 6.6 | Quantity 3, overlapping, needing 2 and 1 | pass | pass |
| 6.7 | Quantity 1, back to back 09:00–09:30 and 09:30–10:00 | pass | pass |
| 6.8 | Quantity 1, same times on different dates | pass | pass |
| 6.9 | Quantity 1, overlap with a CANCELLED allocation | pass | pass |
| 6.10 | Quantity 2, A 09:00–11:00, B 09:00–10:00, C 10:00–11:00 | pass | pass |
| 6.10N | Same, naive sum of all appointments overlapping one appointment | fail | fail |
| 6.11 | Quantity 1, an old booking that was never allocated this resource | pass | pass |
| 6.12 | Quantity 1, overlap with a COMPLETED allocation | pass | pass |
| 6.13 | Quantity 2, A 09:00–11:00, B 09:00–10:00, C 09:30–11:00 | fail | fail |
| 6.14 | Quantity 1, REQUESTED holding a slot and a CONFIRMED booking | fail | fail |
| 6.15 | Quantity 2, four 1-unit bookings in two disjoint pairs | pass | pass |
| 6.15N | Same, naive sum | pass | pass |

Case 6.10N shows the error that the rule avoids: summing everything that overlaps A charges B and C together, although they never run at the same time.

## 3. Mutation checks on object models

The fixture has two professionals, three bookings in generated slots, one pending request, an OPEN referral, a DRAFT referral and a room of quantity 1. All six invariants hold on every object of the fixture, both before each mutation and after it is restored.

| # | Mutation | Violations reported |
|---|---|---|
| M1 | Reverse A1's start and end | R1 on A1 |
| M2 | Remove the referring professional of R1 | R2 on R1 |
| M3 | Remove R1's requested specialty (R1 has no requested professional) | R3 on R1 |
| M4 | Move A3 to 08:00–08:30, outside its slot and the availability | R4 on A3 |
| M5 | A2 starts at 09:15 and overlaps A1 (same professional) | R5 on HP1; also R4 on A2 and R6 on the room, both correct |
| M6 | Allocate the room to a second booking at 09:00 (HP2) | R6 on the room |

## 4. Mutation checks on the OCL

Each mutant changes one rule in a temporary copy of the file. A mutant counts as detected when at least one scenario gives an unexpected result.

| # | Mutant | Detected by |
|---|---|---|
| OM1 | Overlap uses `<=` (adjacent bookings overlap) | 5.1, 5.4, 6.15N and the fixture |
| OM2 | R5 without `a1 <> a2` | 5.1, 5.4, 5.5, 5.7, 5.11–5.13 |
| OM3 | R6 instant test uses `<=` | 6.7, 6.10, 6.15 |
| OM4 | R6 sums everything that overlaps `a` (naive) | 6.10 |
| OM5 | R6 also counts cancelled and completed allocations | 6.9, 6.12 |
| OM6 | R4 rejects every imported slot | 4.9 |
| OM7 | R4 ignores the availability pattern | 4.4, 4.5, 4.7, 4.8 |
| OM8 | R3 requires both a specialty and a professional | 3.1, 3.2 |
| OM9 | R3 without the DRAFT qualification | 3.7 |
| OM10 | R1 allows start = end | 1.2 |
| OM11 | R2 always true | 2.4, 2.5, M2 |
| OM12 | R5 also counts cancelled appointments | 5.7 |

Result: 12 of 12 mutants detected. The submitted file was compared before and after the run and was unchanged.

## 5. Consistency with the DCD and the schema

- **Names.** All 33 names used by the rules exist in the DCD, with the owner and direction the OCL uses:
  - associations: `Appointment.timeSlot`, `Appointment.professional`, `Appointment.serviceType`, `TimeSlot.professional`, `TimeSlot.availability`, `Availability.professional`, `Referral.issuedBy`, `Referral.requestedSpecialty`, `Referral.requestedProfessional`, `Resource.allocated`, `ServiceType.requirements`, `ResourceRequirement.resource`;
  - attributes: `Appointment.date`, `startTime`, `endTime`, `status`; `TimeSlot.date`, `startTime`, `endTime`; `SlotPeriod.date`, `start`, `end`; `Referral.status`; `Resource.quantity`; `ResourceRequirement.quantityNeeded`;
  - the query `Availability.computeSlotPeriods()`;
  - the enumeration literals: all six `AppointmentStatus` values and `ReferralStatus::DRAFT`.
- **Checker self-test.** The name checker reported injected errors in a copy of the OCL file (`self.issuer`, `context Doctor`) and in a copy of the DCD (`allocated` renamed).
- **Schema.** The schema matches the readings used:
  - the `appointments` CHECKs (Rule 1 and the booked statuses), the composite foreign key and the within-slot triggers (Rule 4);
  - the slot no-overlap triggers and the UNIQUE `time_slot_id` (Rule 5);
  - `referrals.issued_by_professional_id NOT NULL` (Rule 2), and the specialty-or-professional CHECK with no DRAFT status (Rule 3);
  - `appointment_resources` with no quantity column and `resource_requirements.quantity_needed` (Rule 6).

  These were read in `PoC/resources/schema.sql` and are listed in `OCL-EXPLANATION.md`.

## 6. What was not done

- No other OCL tool, such as USE or Eclipse OCL Pivot, was run.
- The invariants were not evaluated on the objects of a running application or on a stored database. The runtime side is covered by the JUnit suite and by a smoke test of the packaged application.
