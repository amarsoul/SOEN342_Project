package ats.domain;

import java.util.ArrayList;
import java.util.List;

// this is the resource of the domain model , it is allocated to appointments
public class Resource extends DomainObject {
    
private final String name;
private final int quantity;
private final ResourceType type;           // null for a resource made with the Iteration II constructor
private final ClinicLocation location;     // Located-at 0..1
private final List<Appointment> allocated = new ArrayList<>();



public Resource(String name, int quantity) {
this(name, null, quantity, null);
}

// a resource with its type and location, as the database stores it (quantity = pool size)
public Resource(String name, ResourceType type, int quantity, ClinicLocation location) {
this.name = name;
this.type = type;
this.quantity = quantity;
this.location = location;
}

public ResourceType getType() {
return type;
}

public ClinicLocation getLocation() {
return location;
}

public List<Appointment> getAllocated() {
return allocated;
}



public String getName() { 
return name; 
}


public int getQuantity() { 
return quantity; 
}



public void allocate(Appointment a) {
if (!allocated.contains(a)) {
allocated.add(a);
}
}


public void deallocate(Appointment a) {
allocated.remove(a);
}



// it is to check if there is enough quantity left for this slot
public boolean hasCapacity(TimeSlot ts, int q, Appointment a) {
return quantityInUse(ts, a) + q <= quantity;
}



// the quantity used by the other active appointments on an overlapping slot
private int quantityInUse(TimeSlot ts, Appointment a) {
    
int used = 0;

for (Appointment other : allocated) {
    
if (other == a || !other.isActive() || other.getTimeSlot() == null) {
continue;
}

TimeSlot o = other.getTimeSlot();

if (o.overlaps(ts.getDate(), ts.getStartTime(), ts.getEndTime())) {
used += other.getServiceType().getQuantityNeeded(this);
}

}

return used;
}



@Override
public String toString() {
return name + " (x" + quantity + ")";
}

}