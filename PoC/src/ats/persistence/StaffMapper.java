package ats.persistence;

import ats.domain.AdministrativeStaff;
import java.util.LinkedHashMap;
import java.util.Map;

// administrative_staff <-> AdministrativeStaff (written by the seed only)
public class StaffMapper extends Mapper {

    public StaffMapper(Database db) {
        super(db);
    }

    public void insert(AdministrativeStaff s) {
        s.assignDbId(insert("staff member " + s.getEmployeeId(),
                "INSERT INTO administrative_staff(employee_id, first_name, last_name, phone) VALUES (?, ?, ?, ?)",
                s.getEmployeeId(), s.getFirstName(), s.getLastName(), s.getPhone()));
    }

    // the highest stored E<n> employee number (0 if none)
    public int highestEmployeeNumber() {
        return (int) queryLong("read the employee numbers", "SELECT COALESCE(MAX(CAST(SUBSTR(employee_id, 2) AS INTEGER)), 0) "
                + "FROM administrative_staff WHERE employee_id GLOB 'E[0-9]*'");
    }

    public Map<Long, AdministrativeStaff> loadAll() {
        Map<Long, AdministrativeStaff> result = new LinkedHashMap<>();
        query("load the staff", "SELECT id, employee_id, first_name, last_name, phone FROM administrative_staff ORDER BY id", r -> {
            AdministrativeStaff s = new AdministrativeStaff(r.getString("employee_id"), r.getString("first_name"),
                    r.getString("last_name"), r.getString("phone"));
            s.assignDbId(r.getLong("id"));
            result.put(s.getDbId(), s);
        });
        return result;
    }
}
