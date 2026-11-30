package ats.persistence;

// thrown when the database cannot do what was asked (SQL error, busy database, bad schema...)
// the message is meant to be shown to the user, the SQLException stays as the cause
public class PersistenceException extends RuntimeException {

    public PersistenceException(String message) {
        super(message);
    }

    public PersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
