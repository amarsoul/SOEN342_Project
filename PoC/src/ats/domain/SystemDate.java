package ats.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

// this is the date (and, since Iteration III, the time) of the system. Both can be fixed for
// demonstrations and tests (--today, setTime); otherwise the computer clock is used.
public final class SystemDate {

private static LocalDate fixed;
private static LocalTime fixedTime;



private SystemDate() {
}



public static LocalDate today() {
if (fixed != null) {
return fixed;
}
return LocalDate.now();
}


public static void setToday(LocalDate date) {
fixed = date;
}


// the time of day, to the second
public static LocalTime time() {
if (fixedTime != null) {
return fixedTime;
}
return LocalTime.now().withNano(0);
}


// null goes back to the computer clock
public static void setTime(LocalTime time) {
fixedTime = time == null ? null : time.withNano(0);
}


public static LocalDateTime now() {
return today().atTime(time());
}

}
