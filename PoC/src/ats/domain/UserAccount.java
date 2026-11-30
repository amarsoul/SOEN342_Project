package ats.domain;

// this is the user account of the domain model, it is the user u in the contracts
public class UserAccount extends DomainObject {
    
private final String username;
private final String role;
private final Person person;



public UserAccount(String username, String role, Person person) {
this.username = username;
this.role = role;
this.person = person;
}



public String getUsername() { 
return username; 
}


public String getRole() { 
return role; 
}


public Person getPerson() { 
return person; 
}


public Role role() {
return Role.of(role);
}


// the professional this account identifies, or null (Identifies, D-08)
public HealthcareProfessional getProfessional() {
if (role() == Role.HEALTHCARE_PROFESSIONAL && person instanceof HealthcareProfessional hp) {
return hp;
}
return null;
}


// u's role grants access to clinical information (CO7)
public boolean hasClinicalAccess() {
return getProfessional() != null;
}



@Override
public String toString() {
return person.getFullName() + " (" + username + ")";
}

}