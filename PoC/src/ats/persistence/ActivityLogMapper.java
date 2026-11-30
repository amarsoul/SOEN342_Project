package ats.persistence;

import ats.domain.ActivityLogEntry;
import ats.domain.Patient;
import ats.domain.UserAccount;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// activity_log_entries <-> ActivityLogEntry. Append-only (the schema triggers refuse UPDATE and
// DELETE), so there is only insert and select. The log is not loaded at start-up (Lazy Load,
// mapping section 5 step 11): loadAll is for View Activity Log (Phase 3a) and the tests.
public class ActivityLogMapper extends Mapper {

    public ActivityLogMapper(Database db) {
        super(db);
    }

    public void insert(ActivityLogEntry e) {
        insert("activity log entry " + e.action(),
                "INSERT INTO activity_log_entries(logged_at, action, record_type, performed_by_user_id, patient_id) "
                        + "VALUES (?, ?, ?, ?, ?)",
                e.timestamp(), e.action(), e.recordType(), id(e.performedBy(), "user account"),
                idOrNull(e.concerns(), "patient"));
    }

    public List<ActivityLogEntry> loadAll(Map<Long, UserAccount> users, Map<Long, Patient> patients) {
        List<ActivityLogEntry> result = new ArrayList<>();
        query("load the activity log", "SELECT logged_at, action, record_type, performed_by_user_id, patient_id "
                + "FROM activity_log_entries ORDER BY id", r ->
                result.add(new ActivityLogEntry(timestamp(r, "logged_at"), r.getString("action"), r.getString("record_type"),
                        resolve(users, r.getLong("performed_by_user_id"), "user account"),
                        resolveOrNull(patients, r, "patient_id", "patient"))));
        return result;
    }

    public long count() {
        return queryLong("count the activity log", "SELECT COUNT(*) FROM activity_log_entries");
    }
}
