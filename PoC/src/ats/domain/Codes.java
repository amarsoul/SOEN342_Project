package ats.domain;

// helper for the business codes (PT1, HP12, S0001, A00001): the number after the prefix
final class Codes {

    private Codes() {
    }

    // the number in code, or 0 if code does not have the form prefix + digits
    static int number(String code, String prefix) {
        if (code == null || code.length() <= prefix.length()
                || !code.regionMatches(true, 0, prefix, 0, prefix.length())) {
            return 0;
        }
        String digits = code.substring(prefix.length());
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) {
                return 0;
            }
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
