package ats.persistence;

import ats.domain.ActivityLogEntry;
import ats.domain.AdministrativeStaff;
import ats.domain.Appointment;
import ats.domain.Availability;
import ats.domain.ClinicLocation;
import ats.domain.ClinicalRecord;
import ats.domain.Consultation;
import ats.domain.DomainException;
import ats.domain.DomainObject;
import ats.domain.HealthcareProfessional;
import ats.domain.MedicalSpecialty;
import ats.domain.Patient;
import ats.domain.Referral;
import ats.domain.Registries;
import ats.domain.Resource;
import ats.domain.ServiceType;
import ats.domain.TimeSlot;
import ats.domain.UserAccount;
import ats.domain.WaitingListEntry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Builds the registries (the identity maps) from the database, in foreign-key order
// (DOMAIN-DATABASE-MAPPING.md section 5). Each row becomes exactly one Java object, found again through
// an id -> object map, so every reference to the same row is the same object (==).
// Objects are made with the restore factories: no business rule runs again, no code is generated,
// no slot is held twice and nothing is logged. The counters of the registries follow the highest
// stored code. Nothing is written: loading never seeds or repairs.
public final class DataLoader {

    private final Database db;
    private final Mappers m;

    public DataLoader(Database db) {
        this.db = db;
        this.m = new Mappers(db);
    }

    // loads everything in one read transaction, so the picture is consistent
    public Registries load() {
        return db.inTransaction(c -> {
            try {
                return loadAll();
            } catch (DomainException e) {   // e.g. a duplicate code: the rows do not form a valid model
                throw new PersistenceException("inconsistent database: " + e.getMessage(), e);
            }
        });
    }

    private Registries loadAll() {
        checkForeignKeys();
        Registries reg = new Registries();

        // 1. locations and specialties
        Map<Long, ClinicLocation> locations = m.locations.loadAll();
        locations.values().forEach(reg.locations()::register);
        Map<Long, MedicalSpecialty> specialties = m.specialties.loadAll();
        specialties.values().forEach(reg.specialties()::register);

        // 2. patients, professionals (+ specialties, locations), staff
        Map<Long, Patient> patients = m.patients.loadAll();
        patients.values().forEach(reg.patients()::register);
        Map<Long, ClinicalRecord> records = m.clinicalRecords.loadAll(patients);   // linked to their patients
        Map<Long, HealthcareProfessional> professionals = m.professionals.loadAll(specialties, locations);
        professionals.values().forEach(reg.professionals()::register);
        Map<Long, AdministrativeStaff> staff = m.staff.loadAll();

        // 3. user accounts
        Map<Long, UserAccount> users = m.users.loadAll(patients, professionals, staff);
        users.values().forEach(reg.users()::register);

        // 4. resources, service types (+ providers, requirements)
        Map<Long, Resource> resources = m.resources.loadAll(locations);
        resources.values().forEach(reg.resources()::register);
        Map<Long, ServiceType> serviceTypes = m.serviceTypes.loadAll(specialties, professionals, resources);
        serviceTypes.values().forEach(reg.serviceTypes()::register);

        // 5. availabilities, time slots
        Map<Long, Availability> availabilities = m.availabilities.loadAll(professionals, locations);
        for (Availability av : availabilities.values()) {
            av.getProfessional().addAvailability(av);
        }
        Map<Long, TimeSlot> slots = m.timeSlots.loadAll(professionals, locations, availabilities);
        for (TimeSlot ts : slots.values()) {
            ts.getProfessional().addTimeSlot(ts);
            reg.timeSlots().add(ts);
        }

        // 6. referrals (also added to their patient)
        Map<Long, Referral> referrals = m.referrals.loadAll(patients, professionals, specialties, users);
        referrals.values().forEach(reg.referrals()::register);

        // 7. appointments (with arrival time and notes, without the follow-up link)
        Map<Long, Appointment> appointments = m.appointments.loadAll(patients, users, serviceTypes, professionals,
                slots, referrals);
        appointments.values().forEach(reg.appointments()::register);

        // 8. consultations (+ diagnoses), then the second pass: follow-up requests -> their consultation
        Map<Long, Consultation> consultations = m.consultations.loadAll(records, appointments);
        m.diagnoses.loadAll(consultations);
        m.appointments.loadFollowUpLinks(appointments, consultations);

        // 9. allocated resources, then the whole waiting list (an Offered entry reserves its slot again)
        m.appointments.loadAllocations(appointments, resources);
        Map<Long, WaitingListEntry> entries = m.waitingList.loadAll(patients, users, professionals, specialties,
                serviceTypes, slots, appointments);
        entries.values().forEach(reg.waitingList()::register);

        // 10. derived state: a slot with an appointment is occupied (a cancelled appointment has no slot)
        for (Appointment a : appointments.values()) {
            TimeSlot ts = a.getTimeSlot();
            if (ts != null) {
                if (ts.getOccupant() != null) {
                    throw new PersistenceException("inconsistent database: time slot " + ts.getId()
                            + " is occupied by two appointments");
                }
                if (a.getProfessional() != ts.getProfessional()) {
                    throw new PersistenceException("inconsistent database: appointment "
                            + a.getAppointmentNumber() + " is not with the professional of its slot");
                }
                ts.setAvailable(false);
                ts.setOccupant(a);
            }
            if (a.getReferral() != null) {
                a.getReferral().addAppointment(a);
            }
        }
        // 11. the activity log is loaded only when it is read (loadActivityLog)
        return reg;
    }

    // the stored activity log, resolved against already loaded registries (Lazy Load)
    public List<ActivityLogEntry> loadActivityLog(Registries reg) {
        return db.inTransaction(c -> m.activityLog.loadAll(byId(reg.users().getAll()), byId(reg.patients().getAll())));
    }

    private void checkForeignKeys() {
        long broken = m.patients.queryLong("check the foreign keys", "SELECT COUNT(*) FROM pragma_foreign_key_check");
        if (broken > 0) {
            throw new PersistenceException("inconsistent database: " + broken + " rows refer to missing rows");
        }
    }

    private static <T extends DomainObject> Map<Long, T> byId(List<T> objects) {
        Map<Long, T> map = new HashMap<>();
        for (T o : objects) {
            map.put(o.getDbId(), o);
        }
        return map;
    }
}
