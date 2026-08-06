package uz.uzcloud.keycloak.eimzo;

/**
 * Pulls the PINFL out of an E-IMZO certificate subject.
 *
 * Both paths through the authenticator end up here. E-IMZO-SERVER hands back the
 * subject as a map keyed by raw OID; the browser hands back the same information
 * as the flat "alias" string E-IMZO's own key list uses. The OID is the same in
 * both: 1.2.860.3.16.1.2 is the PINFL, 1.2.860.3.16.1.1 is the TIN of a company,
 * and mixing them up would log a person in as their employer.
 *
 * No Keycloak imports on purpose, so it runs standalone:
 *
 *   java src/main/java/uz/uzcloud/keycloak/eimzo/EimzoPinfl.java
 */
final class EimzoPinfl {

    /** OID carrying an individual's PINFL in Uzbek certificates. */
    static final String PINFL_OID = "1.2.860.3.16.1.2";

    /** A PINFL is exactly 14 digits. */
    private static final int PINFL_LENGTH = 14;

    private EimzoPinfl() {
    }

    /**
     * @param subject an X.500 subject as E-IMZO renders it, e.g.
     *                "CN=QOBILOV...,1.2.860.3.16.1.2=51407036610029,O=...".
     * @return the 14-digit PINFL, or null when the subject carries none.
     */
    static String fromSubject(String subject) {
        if (subject == null) {
            return null;
        }
        // Certificates for company officials also carry an INN under a neighbouring
        // OID, so match the attribute type exactly rather than scanning for digits.
        for (String part : subject.split(",")) {
            int equals = part.indexOf('=');
            if (equals < 0) {
                continue;
            }
            String type = part.substring(0, equals).trim().toUpperCase();
            if (PINFL_OID.equals(type) || "PINFL".equals(type)) {
                return valid(part.substring(equals + 1).trim());
            }
        }
        return null;
    }

    /** @return the value when it looks like a PINFL, null otherwise. */
    static String valid(String value) {
        if (value == null || value.length() != PINFL_LENGTH) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) {
                return null;
            }
        }
        return value;
    }

    public static void main(String[] args) {
        String real = "1.2.860.3.16.1.2=51407036610029,CN=QOBILOV MUXAMMADKOMRON,O=UZCLOUD";
        check("51407036610029".equals(fromSubject(real)), "PINFL is read from the OID form");
        check("51407036610029".equals(fromSubject("PINFL=51407036610029")), "the uppercased PINFL alias also works");
        check("51407036610029".equals(fromSubject("CN=X, 1.2.860.3.16.1.2 = 51407036610029 ")), "spaces around the pair are tolerated");

        // The trap this class exists for: an employee certificate carries both, and
        // the company INN sits one OID away from the person's PINFL.
        String employee = "1.2.860.3.16.1.1=305471790,1.2.860.3.16.1.2=51407036610029,CN=X";
        check("51407036610029".equals(fromSubject(employee)), "the company INN is not mistaken for a PINFL");

        check(fromSubject("1.2.860.3.16.1.1=305471790,CN=ACME") == null, "a company-only certificate yields no PINFL");
        check(fromSubject("CN=X,O=Y") == null, "a subject without the OID yields null");
        check(fromSubject(null) == null, "null is rejected");
        check(fromSubject("1.2.860.3.16.1.2=5140703661002") == null, "13 digits is not a PINFL");
        check(fromSubject("1.2.860.3.16.1.2=5140703661002X") == null, "a non-digit is not a PINFL");
        check(valid("51407036610029") != null, "valid() accepts a 14-digit value");
        check(valid("") == null, "valid() rejects an empty value");
        System.out.println("EimzoPinfl: all checks passed");
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
