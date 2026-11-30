package ats.domain;

import java.util.ArrayList;
import java.util.List;

// this is the registry of the healthcare professionals
// Phase 3b: external physicians (Record External Referral) are kept apart. find, findByName, getAll and
// findMatching return clinic professionals only, so an external physician never gets slots, availability,
// services, a CSV row or an account. They have their own codes (EP1, EP2, ...) and are found by licence.
public class HealthcareProfessionals {

    private final List<HealthcareProfessional> professionals = new ArrayList<>();
    private final List<HealthcareProfessional> externals = new ArrayList<>();
    private int counter = 0;
    private int externalCounter = 0;


    // return the professional with this id or licence number, or null
    public HealthcareProfessional find(String professionalId) {
        String id = professionalId.trim();

        for (HealthcareProfessional hp : professionals) {
            if (hp.getId().equalsIgnoreCase(id)) {
                return hp;
            }
            if (hp.getLicenceNumber() != null && hp.getLicenceNumber().equalsIgnoreCase(id)) {
                return hp;
            }
        }

        return null;
    }



    // find by first and last name, the csv has no licence number
    public HealthcareProfessional findByName(String first, String last){
        for (HealthcareProfessional hp : professionals) {
            if (hp.hasName(first, last)) {
                return hp;
            }
        }

        return null;
    }


    // return the professional, or create it if it does not exist
    public HealthcareProfessional findOrCreate(String first, String last, String profession) {
        HealthcareProfessional hp = findByName(first, last);

        if (hp == null) {
            hp = newProfessional(first, last, profession);
            register(hp);
        }

        return hp;
    }


    // a new professional with the next id, NOT added yet: the controller saves it first, then registers it
    public HealthcareProfessional newProfessional(String first, String last, String profession) {
        return new HealthcareProfessional("HP" + (counter + 1), first.trim(), last.trim(), profession.trim());
    }


    // add a professional (loaded, or new and saved); the counter follows the highest id
    public void register(HealthcareProfessional hp) {
        for (List<HealthcareProfessional> list : List.of(professionals, externals)) {
            for (HealthcareProfessional other : list) {
                if (other.getId().equalsIgnoreCase(hp.getId())) {
                    throw new DomainException("duplicate professional id " + hp.getId());
                }
            }
        }
        if (hp.isExternal()) {
            externals.add(hp);
            externalCounter = Math.max(externalCounter, Codes.number(hp.getId(), "EP"));
            return;
        }
        professionals.add(hp);
        counter = Math.max(counter, Codes.number(hp.getId(), "HP"));
    }


    // a new external physician with the next EP code, NOT added yet (saved first, then registered)
    public HealthcareProfessional newExternalPhysician(String licenceNumber, String first, String last,
                                                       String practiceAddress) {
        return HealthcareProfessional.externalPhysician("EP" + (externalCounter + 1), licenceNumber.trim(),
                first.trim(), last.trim(), practiceAddress);
    }


    // the external physician with this licence number, or null
    public HealthcareProfessional findExternal(String licenceNumber) {
        for (HealthcareProfessional hp : externals) {
            if (hp.getLicenceNumber() != null && hp.getLicenceNumber().equalsIgnoreCase(licenceNumber.trim())) {
                return hp;
            }
        }
        return null;
    }


    // a clinic professional or an external physician with this licence number, or null
    public HealthcareProfessional findByLicence(String licenceNumber) {
        HealthcareProfessional external = findExternal(licenceNumber);
        if (external != null) {
            return external;
        }
        for (HealthcareProfessional hp : professionals) {
            if (hp.getLicenceNumber() != null && hp.getLicenceNumber().equalsIgnoreCase(licenceNumber.trim())) {
                return hp;
            }
        }
        return null;
    }


    public List<HealthcareProfessional> getExternals() {
        return externals;
    }


    // the clinic professionals who specialize in ms and practise at a clinic location (UC3 step 4)
    public List<HealthcareProfessional> practising(MedicalSpecialty ms) {
        List<HealthcareProfessional> result = new ArrayList<>();
        for (HealthcareProfessional hp : professionals) {
            if (hp.specializesIn(ms) && hp.practisesAtClinic()) {
                result.add(hp);
            }
        }
        return result;
    }



   // return the professionals that match the search criteria
    public List<HealthcareProfessional> findMatching(AvailabilityCriteria criteria) {
        List<HealthcareProfessional> result = new ArrayList<>();

        for (HealthcareProfessional hp : professionals) {
            if (criteria.matches(hp)) {
                result.add(hp);
            }
        }

        return result;
    }


    // return all the professionals
    public List<HealthcareProfessional> getAll() {
        return professionals;
    }

}