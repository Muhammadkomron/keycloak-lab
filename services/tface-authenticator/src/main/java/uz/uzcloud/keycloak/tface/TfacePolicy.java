package uz.uzcloud.keycloak.tface;

/**
 * Pure accept/reject rules over a TFace /verify response, plus their self-check.
 * No Keycloak or Jackson imports on purpose, so it runs standalone:
 *
 *   java src/main/java/uz/uzcloud/keycloak/tface/TfacePolicy.java
 */
final class TfacePolicy {

    private TfacePolicy() {
    }

    /**
     * @return null when the response passes every check, otherwise the message key to show.
     */
    static String reject(Double similarity, double minSimilarity,
                         Double livenessScore, double minLiveness,
                         Double deepfakeScore, double minDeepfake,
                         boolean rejectOcclusion, String... occlusionFields) {
        if (score(similarity) < minSimilarity) {
            return "tfaceNoMatch";
        }
        if (score(livenessScore) < minLiveness) {
            return "tfaceLivenessFailed";
        }
        if (score(deepfakeScore) < minDeepfake) {
            return "tfaceDeepfakeFailed";
        }
        if (rejectOcclusion) {
            for (String field : occlusionFields) {
                if (isPositive(field)) {
                    return "tfaceOccluded";
                }
            }
        }
        return null;
    }

    /**
     * A score the service didn't return counts as -1: it fails any real threshold,
     * but still passes a negative one -- which is how a check gets switched off
     * (the dev service runs with -10.0 and returns null liveness/deepfake scores).
     */
    private static double score(Double value) {
        return value == null ? -1.0 : value;
    }

    private static boolean isPositive(String value) {
        return value != null && (value.equalsIgnoreCase("yes") || value.equalsIgnoreCase("true"));
    }

    public static void main(String[] args) {
        // Dev service today: null liveness/deepfake, checks disabled with -10.0 thresholds.
        check(reject(0.52594, 0.4, null, -10.0, null, -10.0, false, (String) null) == null,
                "dev-style response with disabled thresholds should pass");
        check("tfaceNoMatch".equals(reject(0.52594, 0.75, null, -10.0, null, -10.0, false, (String) null)),
                "similarity below threshold should be rejected");
        // Same null scores, but with the checks actually enabled.
        check("tfaceLivenessFailed".equals(reject(0.9, 0.75, null, 0.5, 1.0, 0.5, false, (String) null)),
                "missing liveness score should fail an enabled liveness check");
        check("tfaceDeepfakeFailed".equals(reject(0.9, 0.75, 0.84, 0.5, 0.2, 0.5, false, (String) null)),
                "deepfake score below threshold should be rejected");
        check(reject(0.9, 0.75, 0.84, 0.5, 1.0, 0.5, false, "yes") == null,
                "occlusion is ignored while the occlusion check is off");
        check("tfaceOccluded".equals(reject(0.9, 0.75, 0.84, 0.5, 1.0, 0.5, true, "yes")),
                "occlusion should be rejected once the check is on");
        check("tfaceOccluded".equals(reject(0.9, 0.75, 0.84, 0.5, 1.0, 0.5, true, "no", "true")),
                "either of faceOcclusion/mask reading positive should be rejected");
        check(reject(0.9, 0.75, 0.84, 0.5, 1.0, 0.5, true, "no", null) == null,
                "'no' occlusion should pass the occlusion check");
        System.out.println("TfacePolicy: all checks passed");
    }

    private static void check(boolean condition, String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
