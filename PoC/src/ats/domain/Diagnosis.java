package ats.domain;

// a diagnosis recorded during a consultation (Consultation Records Diagnosis, composition).
// UC2 Technology and Data Variations 4b: a code (for example ICD-10) and a free-text description.
public class Diagnosis extends DomainObject {

    private final Consultation consultation;
    private final String code;
    private final String description;

    public Diagnosis(Consultation consultation, String code, String description) {
        if (consultation == null) {
            throw new DomainException("a diagnosis belongs to a consultation");
        }
        if (code == null || code.isBlank()) {
            throw new DomainException("the diagnosis code is required");
        }
        if (description == null || description.isBlank()) {
            throw new DomainException("the diagnosis description is required");
        }
        this.consultation = consultation;
        this.code = code.trim();
        this.description = description.trim();
    }

    public Consultation getConsultation() {
        return consultation;
    }

    public String getCode() {
        return code;
    }

    public String getDescription() {
        return description;
    }

    @Override
    public String toString() {
        return code + " " + description;
    }
}
