# OCL Constraints: Explanation (Iteration III)

This document explains the six invariants in `AppointmentTrackingSystem.ocl`. Every name they use (class, attribute, association end, operation, enumeration literal) is taken from the Iteration III design class diagram, `Class-diagram/Design-class-diagram.puml`. The validation results are in `OCL-VALIDATION.md`.

## Conventions

- **Notation.** The invariants use OCL 2 as taught in the course: `context`, `inv`, `def`, `self`, `let`, `implies`, `forAll`, `exists`, `select`, `collect`, `sum` and `asSet`. A missing value is tested with `oclIsUndefined()`, the standard OCL test for an empty `[0..1]` attribute or association end.
- **Dates and times.** The DCD types are `LocalDate` and `LocalTime`. The OCL compares them with `=`, `<>`, `<` and `<=` only. They are read as ordered values: a time is its number of minutes since midnight, and a date is its day number. No other date or time operation is assumed.
- **Half-open intervals.** An appointment occupies `[startTime, endTime)`. Two intervals overlap only if each one starts strictly before the other one ends. So 09:00–09:30 and 09:30–10:00 do not overlap (Iteration III specification, footnote 1).
- **Helper definitions.** The file defines six helpers with `def:`. They are not business rules; they name the sub-expressions that several rules share:

| Helper | Meaning |
|---|---|
| `Appointment::isScheduled` | `date`, `startTime` and `endTime` are all set |
| `Appointment::isBooked` | status is CONFIRMED, ARRIVED, COMPLETED or NO_SHOW |
| `Appointment::reservesProfessionalTime` | not CANCELLED, has a professional, and is scheduled |
| `Appointment::usesResourceCapacity` | REQUESTED, CONFIRMED or ARRIVED (the statuses of `Appointment.isActive()`), and scheduled |
| `Appointment::overlapsWith(other)` | same date, and each appointment starts strictly before the other ends |
| `Resource::unitsUsedBy(a)` | the `quantityNeeded` of the requirement of `a.serviceType` for this resource, or 0 if there is none (the value of the DCD query `ServiceType::getQuantityNeeded(r)`) |

### Appointment statuses

| Status | Holds a time slot? | Rule 4 (within availability) | Rule 5 (professional) | Rule 6 (resource) |
|---|---|---|---|---|
| REQUESTED without a slot (pending follow-up request of CO12) | no; no date or times | not a booking | not counted | not counted |
| REQUESTED holding a slot: UC1 between CO4 and CO5 (in memory), or a submitted patient request (Request Appointment, CO41, stored with its reserved slot and no number) | yes | checked | counted | counted |
| CONFIRMED, ARRIVED | yes | checked | counted | counted |
| COMPLETED, NO_SHOW | yes (the slot is kept as history) | checked | counted | not counted (history) |
| CANCELLED | no (CO29 releases the slot; date, times and resources are kept as history) | not a booking | not counted | not counted |

The two history statuses are treated differently on purpose:
- **Professional (Rule 5).** A completed or no-show appointment still occupies its slot, and no other appointment can take that time. Counting it makes Rule 5 stronger, and the implementation still satisfies it.
- **Resource (Rule 6).** Capacity is counted only for active appointments, as in `Resource.hasCapacity` and the capacity SQL (decision D-09).

---

## Rule 1. Appointment start before end

**A. Official requirement.** "Every appointment must have a start time earlier than its end time."

**B. Context.** `Appointment`

**C. Formal expression**

```ocl
context Appointment
inv R1_AppointmentStartsBeforeItEnds:
    (self.startTime.oclIsUndefined() = self.endTime.oclIsUndefined())
    and (self.isBooked implies self.isScheduled)
    and ((not self.startTime.oclIsUndefined() and not self.endTime.oclIsUndefined())
         implies self.startTime < self.endTime)
```

**D. Explanation.** The rule has three parts:
1. An appointment has both a start and an end time, or neither.
2. A booked appointment always has its date and times.
3. Whenever both times are set, the start is strictly earlier than the end.

So 10:00–10:00 and 11:00–10:00 are rejected, and 09:00–09:30 is accepted.

**E. Navigation.** Attributes `Appointment.startTime`, `endTime`, `date` and `status`; helpers `isBooked` and `isScheduled`.

**F. Lifecycle.** A pending request is stored with status REQUESTED and no appointment number. There are two kinds:
- A **follow-up request** (CO12) is stored with no slot, no date and no times. Staff choose the slot later, in Confirm Pending Appointment.
- A **patient's appointment request** (Request Appointment, CO41) is stored **with** its reserved slot, professional, date and times, copied from the slot. It is a pending request that has times, so the comparison applies to it like to a booked appointment.

The literal sentence would require every appointment to have a start time. Written without the guard, `self.startTime < self.endTime` evaluates to `invalid` for a follow-up request, so the invariant would reject a workflow that the use cases require.

There are three readings of the rule:
1. **The literal specification:** every Appointment object has both times, and the start is earlier.
2. **The lifecycle-aware invariant above:** it applies the comparison to every appointment that has times, and it requires times for every booked appointment. It is not identical to the literal wording, because an unscheduled follow-up request has no times and is accepted.
3. **Java and SQLite:** they enforce the same lifecycle-aware rule, as described in H.

A cancelled appointment keeps its date and times as history, and the rule still checks them.

**G. Validation.** Pass: 09:00–09:30 CONFIRMED; a pending follow-up request with no times; a CANCELLED appointment that kept 09:00–09:30. Fail: 10:00–10:00; 11:00–10:00; a CONFIRMED appointment without times; a start time with no end time. The literal form gives `invalid` on the pending request (OCL-VALIDATION.md, cases 1.1–1.8).

**H. Implementation.**
- **Java.**
  - `Appointment.selectSlot` and `moveTo` copy the date and both times from the selected slot.
  - The slot's times come from `Availability.specify` (start must be before end, whole slots) or from the CSV import (`Console.importAvailability` refuses a row whose start is not before its end).
- **SQLite (appointments table).**
  - `CHECK (start_time IS NULL OR end_time IS NULL OR start_time < end_time)`.
  - A CHECK that date, start and end are all set or all null.
  - A CHECK that every status other than REQUESTED and CANCELLED has a number, a professional, a slot and a date.
- **SQLite (slots and availabilities).** `time_slots` and `availabilities` have `CHECK (start_time < end_time)`.

**I. Known differences.** The invariant is conditional on the appointment having times, as explained in F. In Java, the public setters `setStartTime` and `setDate` do not validate, but no production code calls them. The `TimeSlot` constructor does not check that start is before end; every slot the program creates comes from a validated availability or CSV row, and the database refuses an invalid slot.

---

## Rule 2. Every referral identifies its referring professional

**A. Official requirement.** "Every referral must identify a referring professional."

**B. Context.** `Referral`

**C. Formal expression**

```ocl
context Referral
inv R2_ReferralIdentifiesReferringProfessional:
    not self.issuedBy.oclIsUndefined()
```

**D. Explanation.** The `issuedBy` end (multiplicity 1 in the DCD) must always refer to a `HealthcareProfessional`.

**E. Navigation.** Association end `Referral.issuedBy : HealthcareProfessional [1]`.

**F. Lifecycle.** The rule has no exception: it covers drafts, internal referrals (UC3) and external referrals.
- `Referral.draft(p, issuedBy, d)` (CO14) refuses a null issuer, or one who does not practise at the clinic.
- `Referral.received(...)` (Record External Referral) requires an external physician. In the DCD, an external physician is a `HealthcareProfessional` with `external = true`, so both workflows identify a `HealthcareProfessional`.

**G. Validation.** Pass: an internal OPEN referral issued by HP1; an external referral issued by an external physician; a DRAFT with an issuer. Fail: an OPEN referral without an issuer; a DRAFT without an issuer (cases 2.1–2.6, mutation M2).

**H. Implementation.**
- **Java.** `Referral.draft` and `Referral.received` check the issuer; `Referral.submit` refuses a referral whose `missingInformation()` includes "the referring professional".
- **Mapper.** `ReferralMapper.insert` refuses a referral without an issuer ("the referring professional is missing (OCL rule 2)").
- **SQLite.** `referrals.issued_by_professional_id INTEGER NOT NULL REFERENCES healthcare_professionals (id)`.

**I. Known differences.** Not every Java object that can be built satisfies this rule:
- The public Iteration II constructor `Referral(String, LocalDate, String, Patient, MedicalSpecialty, HealthcareProfessional)`, and `Referrals.record(...)` which calls it, create an OPEN referral with no issuer.
- The public nine-argument constructor (used by `Referral.restore`) also accepts a null issuer.

No production workflow calls either of them in a way that leaves the issuer missing, and the only remaining use of the six-argument constructor is `MapperRoundTripTest.invalidReferralsAreNotStored`, which shows that such a referral cannot be stored. The rule was not weakened to admit these objects. Making the constructors check the issuer, or removing the unused one, would close the gap (recorded as an implementation issue in the final UML review).

---

## Rule 3. Every referral identifies a requested specialty or professional

**A. Official requirement.** "Every referral must identify a requested specialty or professional." The assignment notes that this can be shown in the diagram, but asks for an explicit OCL expression.

**B. Context.** `Referral`

**C. Formal expression**

```ocl
context Referral
inv R3_ReferralIdentifiesRequestedSpecialtyOrProfessional:
    self.status <> ReferralStatus::DRAFT
    implies (not self.requestedSpecialty.oclIsUndefined()
             or not self.requestedProfessional.oclIsUndefined())
```

**D. Explanation.** Every referral that is not a draft requests a specialty, a professional, or both (inclusive or). It is invalid only when both are missing.

**E. Navigation.** Association ends `Referral.requestedSpecialty : MedicalSpecialty [0..1]` and `Referral.requestedProfessional : HealthcareProfessional [0..1]`; attribute `Referral.status`; literal `ReferralStatus::DRAFT`.

**F. Lifecycle.** UC3 builds a referral in steps:
- CO14 creates a DRAFT with no request.
- CO15 and CO16 add the specialty or the professional.
- CO17 adds the reason and priority.
- CO18 submits it (DRAFT → OPEN). `Referral.submit` refuses it if both requested ends are empty.

A draft is session state: it is never stored (the database has no DRAFT status), and CO19 discards it. The literal sentence, applied to every object at every moment, would reject the draft that CO14 creates, so the invariant applies to every submitted referral (OPEN, SCHEDULED, COMPLETED, CANCELLED). The literal form without the guard is shown in the validation and rejects the fresh draft (case 3.7L).

Rule 2 is not qualified in this way, because the draft already has its issuer.

**G. Validation.**

| Case | Expected |
|---|---|
| Specialty only | valid |
| Professional only | valid |
| Both | valid |
| Neither, on an OPEN, SCHEDULED or CANCELLED referral | invalid |
| A DRAFT with neither | accepted, with the literal form shown for comparison |

See cases 3.1–3.8 and mutation M3.

**H. Implementation.**
- **Java.** `Referral.submit` checks `missingInformation()` ("a requested specialty or professional"); `Referrals.record` refuses a referral with neither.
- **Mapper.** `ReferralMapper.insert` refuses a DRAFT, and a referral with neither.
- **SQLite.** `CHECK (requested_specialty_id IS NOT NULL OR requested_professional_id IS NOT NULL)`, and the `status` CHECK does not include DRAFT.

**I. Known differences.**
- The invariant is qualified for drafts, as explained in F.
- The six-argument and nine-argument public constructors can build an OPEN referral with neither end set (see Rule 2, I). No workflow does this, and the mapper and the database refuse to store such a referral.

---

## Rule 4. A booked appointment is within the professional's availability

**A. Official requirement.** "A booked appointment must be within the availability period of the professional's schedule."

**B. Context.** `Appointment`

**C. Formal expression**

```ocl
context Appointment
inv R4_BookedAppointmentWithinProfessionalAvailability:
    (self.isBooked
     or (self.status = AppointmentStatus::REQUESTED and not self.timeSlot.oclIsUndefined()))
    implies
    (not self.timeSlot.oclIsUndefined()
     and self.isScheduled
     and self.timeSlot.professional = self.professional
     and self.date = self.timeSlot.date
     and self.timeSlot.startTime <= self.startTime
     and self.endTime <= self.timeSlot.endTime
     and (self.timeSlot.availability.oclIsUndefined()
          or (self.timeSlot.availability.professional = self.professional
              and self.timeSlot.availability.computeSlotPeriods()
                    ->exists(p : SlotPeriod |
                         p.date = self.date
                         and p.start <= self.startTime
                         and self.endTime <= p.end))))
```

**D. Explanation.** In the domain model, a professional's schedule is the set of time slots they are available during (`HealthcareProfessional.timeSlots`). A booked appointment, or a request that already holds a slot, must:
1. hold a slot;
2. have the slot's professional;
3. be on the slot's date;
4. start no earlier than the slot starts;
5. end no later than the slot ends.

If the slot was generated by an `Availability`, that availability must belong to the same professional. One of the periods it generates must also contain the appointment on that date. `computeSlotPeriods()` applies the date range, the daily, weekly or monthly pattern, and the daily start and end, so a date outside the pattern (for example a Tuesday for a Monday/Wednesday availability) has no period and fails. A slot imported from CSV has no `Availability` (CO26), and that slot is itself the professional's declared availability period.

**E. Navigation.**
- `Appointment`: attributes `status`, `date`, `startTime`, `endTime`; ends `timeSlot [0..1]` and `professional [0..1]`.
- `TimeSlot`: attributes `date`, `startTime`, `endTime`; ends `professional [1]` and `availability [0..1]`.
- `Availability`: end `professional [1]`; query `computeSlotPeriods() : List<SlotPeriod>`.
- `SlotPeriod`: attributes `date`, `start`, `end`.

No `dayOfWeek` attribute is assumed on `TimeSlot`.

**F. Lifecycle.**
- **Checked:** CONFIRMED, ARRIVED, COMPLETED and NO_SHOW appointments (the booked statuses; they always hold a slot), and a REQUESTED appointment that holds a slot (a UC1 booking before CO5, or a submitted patient request, CO41).
- **Not bookings:** a pending REQUESTED follow-up request with no slot (CO12), and a CANCELLED appointment, which released its slot (CO29) and keeps its times only as history.
- `computeSlotPeriods()` is a query operation of the DCD (it has no side effects). It returns a list, so OCL sees it as a `Sequence(SlotPeriod)`.

**G. Validation.**

| Case | Expected |
|---|---|
| Appointment exactly covering its generated slot | pass |
| Appointment contained in its slot (13:10–13:40 in 13:00–14:00) | pass |
| Valid imported CSV slot | pass |
| Unscheduled pending follow-up request (CO12) | pass |
| REQUESTED holding a slot, ARRIVED, COMPLETED and NO_SHOW in their slots | pass |
| Starts before its slot | fail |
| Slot before the availability's start (08:30 for 09:00) | fail |
| Slot after the availability's end | fail |
| Another professional's slot | fail |
| A day outside the weekly pattern | fail |
| A date after `toDate` | fail |
| Imported slot with an appointment ending after it | fail |
| CONFIRMED with no slot | fail |
| Slot linked to another professional's availability | fail |

See cases 4.1–4.18 and mutation M4.

**H. Implementation.**
- **Java.**
  - `Appointment.selectSlot` (CO4) and `moveTo` (Reschedule) set the professional, date and times from the slot.
  - `Availability.confirm` creates slots only from `computeSlotPeriods()` (CO24).
  - `Console.importAvailability` creates imported slots with no availability (CO26).
  - `Appointment.confirm` refuses an appointment without a slot.
- **SQLite.**
  - The composite foreign key `appointments (time_slot_id, professional_id) → time_slots (id, professional_id)`: the slot belongs to the appointment's professional.
  - Triggers `trg_appointments_within_slot_insert` and `trg_appointments_within_slot_update`: same date, and the appointment lies within the slot.
  - Trigger `trg_time_slots_occupied_update`: an occupied slot cannot be changed so that it no longer contains its appointment.
  - The CHECK that booked statuses hold a slot.

**I. Known differences.** No database constraint checks that a generated slot matches its availability's pattern; that part is ensured only by `Availability.confirm`. Java sets an appointment's times equal to its slot's times. The invariant allows any appointment contained in the slot, which is the meaning of "within".

---

## Rule 5. A professional is not double-booked

**A. Official requirement.** "A professional may not be double booked." (No two distinct appointments for a given professional may overlap.)

**B. Context.** `HealthcareProfessional`

**C. Formal expression**

```ocl
context HealthcareProfessional
inv R5_ProfessionalIsNotDoubleBooked:
    let bookings : Set(Appointment) =
        Appointment.allInstances()
            ->select(a : Appointment | a.professional = self and a.reservesProfessionalTime)
    in
    bookings->forAll(a1, a2 : Appointment | a1 <> a2 implies not a1.overlapsWith(a2))
```

with

```ocl
def: overlapsWith(other : Appointment) : Boolean =
    self.date = other.date
    and self.startTime < other.endTime
    and other.startTime < self.endTime
```

**D. Explanation.** Take every appointment of this professional that occupies their time. For every pair of distinct appointments, the two must not overlap: they are on different dates, or one ends at or before the moment the other starts. The comparison uses the appointments' own dates and times, not their slots. So two overlapping appointments are caught even when they use two different slots.

**E. Navigation.** `Appointment.allInstances()`, `Appointment.professional`, `status`, `date`, `startTime`, `endTime`. The DCD has no navigable association from `HealthcareProfessional` to `Appointment`, so `allInstances()` is used rather than an invented `appointments` end. Its scope is every `Appointment` object of the system state, that is, the appointments registry. `HealthcareProfessional.timeSlots` and `TimeSlot.occupant` would reach only appointments that hold a slot, so they were not used.

**F. Lifecycle.** Counted: every appointment that is not cancelled and has a professional, a date and times (`reservesProfessionalTime`). This covers REQUESTED with a held slot, CONFIRMED, ARRIVED, and the completed or no-show history.

Not counted:
- CANCELLED appointments, which released their slot.
- Unscheduled follow-up requests (CO12), which have no times. A submitted patient request (CO41) holds its slot and is counted.

`a1 <> a2` is an identity test, so an appointment never conflicts with itself.

**G. Validation.**

| A | B | Overlap? | Result |
|---|---|---|---|
| 09:00–09:30 | 09:30–10:00 | no | pass |
| 09:00–09:30 | 09:15–09:45 | yes | fail |
| 09:00–10:00 | 09:00–10:00 | yes | fail |
| 09:00–10:00 | 10:00–11:00 | no | pass |
| Dec 1, 09:00–10:00 | Dec 2, 09:00–10:00 | no | pass |
| 09:00–10:00 | 09:15–09:30 (contained) | yes | fail |
| 09:00–10:00 | 09:00–10:00 CANCELLED | ignored | pass |
| COMPLETED 09:00–10:00 | 09:30–10:00 | yes | fail |

Also tested: one booking only; the same time for two professionals; and an unscheduled pending request (cases 5.1–5.13, mutation M5). Every pair uses two different slots.

**H. Implementation.**
- **SQLite.**
  - Triggers `trg_time_slots_no_overlap_insert` and `trg_time_slots_no_overlap_update`: a professional's slots never overlap (half-open), at any location.
  - `appointments.time_slot_id` UNIQUE: one appointment per slot.
  - The composite foreign key and the within-slot triggers (Rule 4): an appointment is inside a slot of its own professional.
  - CHECK `status <> 'CANCELLED' OR time_slot_id IS NULL`.
- **Java.**
  - `Availability.confirm` skips periods that overlap an existing slot (`HealthcareProfessional.overlapsExistingSlot`), and the CSV import refuses such rows.
  - `TimeSlot.isBookable` requires the slot to be free.
  - The booking transaction re-checks `AppointmentMapper.isSlotOccupied` (BEGIN IMMEDIATE), and so does the submission of a patient's request (CO41).
  - Confirming a request that reserved its slot (CO48, form A) uses the ownership check `AppointmentMapper.isReservedRequestUnchanged` instead: the stored row is still this request on the same slot and no other row holds the slot. `isSlotOccupied` would find the request itself.

Together, these give the invariant: two appointments with slots are in two non-overlapping slots of the same professional, or in slots of different professionals.

**I. Known differences.** The implementation enforces the rule through slots, not by comparing appointments directly. The two are equivalent only together with Rule 4, which places every booked appointment inside its slot. `Appointment.isActive()` counts REQUESTED, CONFIRMED and ARRIVED. Rule 5 also counts COMPLETED and NO_SHOW, because those appointments keep their slot. This is stronger than `isActive()`, and the implementation satisfies it.

---

## Rule 6. No resource is double-booked

**A. Official requirement.** "No resources may be double booked."

**B. Context.** `Resource`

**C. Formal expression**

```ocl
context Resource
inv R6_ResourceIsNotDoubleBooked:
    let active : Set(Appointment) =
        self.allocated->select(a : Appointment | a.usesResourceCapacity)->asSet()
    in
    active->forAll(a : Appointment |
        active->select(b : Appointment |
                    b.date = a.date
                    and b.startTime <= a.startTime
                    and a.startTime < b.endTime)
              ->collect(b : Appointment | self.unitsUsedBy(b))
              ->sum()
        <= self.quantity)
```

with

```ocl
context Resource
def: unitsUsedBy(a : Appointment) : Integer =
    a.serviceType.requirements
        ->select(rr : ResourceRequirement | rr.resource = self)
        ->collect(rr : ResourceRequirement | rr.quantityNeeded)
        ->sum()
```

**D. Explanation.** A resource is a pool of `quantity` identical units. For example, "Examination Room" with quantity 2 can serve two appointments at the same time. The rule checks actual simultaneous use: at every moment, the units used by the appointments in progress must not exceed `quantity`.

The total in use changes only when an appointment starts or ends, and it can only increase at a start. So the maximum is reached at the start time of some appointment, and it is enough to check those moments. At the start of appointment `a`, the appointments in progress are those `b` on the same date with `b.startTime <= a.startTime < b.endTime`. The second comparison is strict, so an appointment that ends exactly when `a` starts is not counted (half-open intervals).

Appointments that overlap `a` but not each other are never added together. For A 09:00–11:00, B 09:00–10:00 and C 10:00–11:00 with quantity 2, the rule computes 2 at 09:00 (A, B) and 2 at 10:00 (A, C). It does not compute 3, so the state is valid.

**E. Navigation.**
- `Resource.quantity` and `Resource.allocated` (the appointments the resource is actually allocated to).
- On each appointment: `Appointment.status`, `date`, `startTime`, `endTime` and `serviceType`.
- `ServiceType.requirements`, `ResourceRequirement.resource` and `ResourceRequirement.quantityNeeded`.

**F. Lifecycle and quantities.**
- **Allocation versus requirement.** `Resource.allocated` records the actual allocation (`appointment_resources`). A resource is charged only to an appointment it was allocated to. A requirement added to a service after a booking (CO36) is not applied to the old booking (it is not retroactive), so the old booking is not charged for it.
- **Quantity.** The allocated quantity is not stored: `appointment_resources` has no quantity column (decision D-09). It is the current `quantityNeeded` of the appointment's service for that resource, which is what `unitsUsedBy` computes, the same value as `ServiceType.getQuantityNeeded(r)`. The formal model does not invent a stored quantity.
- **Status.** Only appointments that are REQUESTED (holding a slot), CONFIRMED or ARRIVED, and that have times, use capacity. CANCELLED, COMPLETED and NO_SHOW appointments keep their allocation as history but no longer use capacity (CO29 note, `Appointment.isActive()`).

**G. Validation.**

| # | Case | Result |
|---|---|---|
| 1 | Quantity 1, one active booking | pass |
| 2 | Quantity 1, two overlapping active bookings | fail |
| 3 | Quantity 2, two overlapping, 1 each | pass |
| 4 | Quantity 2, three overlapping, 1 each | fail |
| 5 | Quantity 3, overlapping bookings needing 2 and 2 | fail |
| 6 | Quantity 3, overlapping bookings needing 2 and 1 | pass |
| 7 | Back-to-back appointments | pass |
| 8 | Different dates | pass |
| 9 | Cancelled appointment with a historical allocation | not counted, pass |
| 10 | A 09:00–11:00, B 09:00–10:00, C 10:00–11:00, quantity 2 | pass (the naive sum of everything overlapping A gives 3 and fails; shown as case 6.10N) |
| 11 | Old booking never allocated a later requirement | not charged, pass |

Also tested:
- a COMPLETED allocation (not counted);
- a real triple overlap (A 09:00–11:00, B 09:00–10:00, C 09:30–11:00, quantity 2): fail;
- a REQUESTED appointment holding a slot (counted).

See cases 6.1–6.15 and mutation M6.

**H. Implementation.**
- **Java.**
  - `TimeSlot.isBookable` calls `Resource.hasCapacity(ts, q, booking)`, which uses `quantityInUse`.
  - The booking transaction re-checks `AppointmentMapper.quantityInUse(r, ts)` against `quantity(r)` (CO5, BEGIN IMMEDIATE), and so do Reschedule, the submission of a patient's request (CO41) and Confirm Pending Appointment.
  - A submitted patient request is REQUESTED, so it uses capacity while it waits. When it is confirmed (CO48, form A), `quantityInUse(r, ts, a)` leaves the request itself out, so it is not counted twice, and its stored allocations are kept, not inserted again.
  - `ServiceTypeMapper.wouldOverload` stops CO36 from raising a requirement above what existing active bookings allow.
- **SQLite.**
  - Trigger `trg_resources_quantity_below_allocations` refuses lowering a resource's quantity below what active overlapping appointments use.
  - Triggers `trg_resource_requirements_quantity` and `trg_resource_requirements_quantity_update`, and `trg_resources_quantity_below_requirement`, keep `quantityNeeded <= quantity`.

**I. Known differences.**
- **The implementation is stricter than the invariant.** At booking time, Java and SQL add up all active allocations that overlap the new slot, whether or not they overlap each other. This sum is never smaller than the real peak, so the check never allows a double booking. It can refuse a booking that the invariant allows. Example: quantity 2, existing A 09:00–10:00 and B 10:00–11:00, new C 09:00–11:00. The sum is 3, so C is refused, although at most 2 units are ever in use.
- **The database does not enforce the capacity rule for new bookings.** No trigger refuses an over-capacity booking; it is enforced by the application inside the booking transaction.
- **Quantity changes.** If CO36 changes the quantity of an existing requirement, active bookings are charged the new value. `wouldOverload` refuses a change that would break the rule.

---

## Summary of the qualifications

| Rule | Unconditional as written in the assignment? | Qualification, and why |
|---|---|---|
| 1 | No | Applies to appointments that have times. A pending follow-up request (CO12) has none yet; a pending patient request (CO41) has them from its reserved slot; booked appointments must have them. |
| 2 | Yes | None. Two public constructors can still build a referral without an issuer; this is reported, not hidden (Rule 2, I). |
| 3 | No | Applies to submitted referrals. A DRAFT is never stored and is completed before CO18. |
| 4 | Yes, for booked appointments | "Booked" is defined by status, and a REQUESTED appointment holding a slot is included. Imported slots count as availability. |
| 5 | Yes | Cancelled appointments and unscheduled requests do not occupy the professional's time. |
| 6 | Yes | Capacity is counted for active appointments only, as in the implementation. |
