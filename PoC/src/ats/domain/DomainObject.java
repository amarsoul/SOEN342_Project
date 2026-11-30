package ats.domain;

// Layer Supertype (Identity Field): the database id of a persistent object.
// It is null for a new object and is set once, by the persistence layer, when the
// object is inserted or loaded. It is never shown to users: they keep using the
// business codes (PT1, HP1, ST1, S0001, A00001, R1).
public abstract class DomainObject {

    private Long dbId;

    public Long getDbId() {
        return dbId;
    }

    // true until the object has been saved or loaded
    public boolean isNew() {
        return dbId == null;
    }

    // called by a mapper after INSERT (generated key) or when loading a row; only once
    public void assignDbId(long id) {
        if (dbId != null) {
            throw new IllegalStateException(getClass().getSimpleName() + " already has database id " + dbId);
        }
        dbId = id;
    }
}
