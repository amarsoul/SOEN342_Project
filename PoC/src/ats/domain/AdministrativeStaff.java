package ats.domain;

//this is the administrative staff of the domain model, in the contract it is the user u authentificationn

public class AdministrativeStaff extends Person{
private final String employeeId;

public AdministrativeStaff(String employeeId,String firstName, String lastName){
this(employeeId, firstName, lastName, null);
}

// used when loading a stored staff member (the phone is optional)
public AdministrativeStaff(String employeeId, String firstName, String lastName, String phone){
super(firstName, lastName, phone);
this.employeeId = employeeId;
}

public String getEmployeeId(){
return employeeId;
}   

}