package uz.uzcloud.keycloak.smsauth;

/**
 * Uzbek mobile number handling: bring whatever the user typed to a canonical
 * 998XXYYYYYYY, then check the operator prefix against an allow-list.
 *
 * No Keycloak imports on purpose, so it runs standalone:
 *
 *   java src/main/java/uz/uzcloud/keycloak/smsauth/PhoneNumbers.java
 */
final class PhoneNumbers {

    private static final String COUNTRY_CODE = "998";

    /** 998 + two-digit operator code + seven digits. */
    private static final int FULL_LENGTH = 12;
    private static final int NATIONAL_LENGTH = 9;

    private PhoneNumbers() {
    }

    /**
     * @return the number as 998XXYYYYYYY, or null when it isn't a valid Uzbek mobile
     *         number. Accepts "+998 99 870 51 91", "998998705191" and "998705191".
     */
    static String normalize(String input) {
        if (input == null) {
            return null;
        }
        String digits = input.replaceAll("[^0-9]", "");
        if (digits.length() == NATIONAL_LENGTH) {
            digits = COUNTRY_CODE + digits;
        }
        return digits.length() == FULL_LENGTH && digits.startsWith(COUNTRY_CODE) ? digits : null;
    }

    /** The two-digit operator code of an already-normalized number. */
    static String operatorCode(String normalized) {
        return normalized == null ? null : normalized.substring(3, 5);
    }

    /**
     * @param allowedPrefixes comma-separated operator codes; blank means "any operator",
     *                        which is how the check is switched off.
     */
    static boolean prefixAllowed(String normalized, String allowedPrefixes) {
        if (allowedPrefixes == null || allowedPrefixes.isBlank()) {
            return true;
        }
        String code = operatorCode(normalized);
        if (code == null) {
            return false;
        }
        for (String allowed : allowedPrefixes.split(",")) {
            if (code.equals(allowed.trim())) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) {
        check("998998705191".equals(normalize("+998 99 870 51 91")), "spaces and + are stripped");
        check("998998705191".equals(normalize("998998705191")), "already canonical stays put");
        check("998998705191".equals(normalize("998705191")), "national form gains the country code");
        check(normalize("99870519") == null, "too short is rejected");
        check(normalize("9989987051911") == null, "too long is rejected");
        check(normalize("777998705191") == null, "wrong country code is rejected");
        check(normalize(null) == null, "null is rejected");

        check("99".equals(operatorCode("998998705191")), "operator code is the two digits after 998");

        // The Uzmobile set: 77 and 99 GSM, 95 CDMA.
        check(prefixAllowed("998998705191", "77,95,99"), "Uzmobile 99 passes");
        check(prefixAllowed("998771234567", "77,95,99"), "Uzmobile 77 passes");
        check(prefixAllowed("998951234567", "77,95,99"), "Uzmobile 95 passes");
        check(!prefixAllowed("998901234567", "77,95,99"), "Beeline 90 is refused");
        check(!prefixAllowed("998331234567", "77,95,99"), "Humans 33 is refused");
        check(prefixAllowed("998901234567", ""), "blank list allows any operator");
        check(prefixAllowed("998951234567", " 95 , 99 "), "spaces around list entries are tolerated");
        System.out.println("PhoneNumbers: all checks passed");
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
