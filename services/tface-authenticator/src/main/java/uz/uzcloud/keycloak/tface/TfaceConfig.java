package uz.uzcloud.keycloak.tface;

import org.keycloak.provider.ProviderConfigProperty;

import java.util.List;
import java.util.Map;

/** Admin-console config keys for the TFace authenticator, and their env fallbacks. */
final class TfaceConfig {

    static final String SERVICE_URL = "tfaceUrl";
    static final String USERNAME = "tfaceUsername";
    static final String PASSWORD = "tfacePassword";
    static final String PHOTO_FIELD = "tfacePhotoField";
    static final String MIN_SIMILARITY = "minSimilarity";
    static final String MIN_LIVENESS = "minLivenessScore";
    static final String MIN_DEEPFAKE = "minDeepfakeScore";
    static final String REJECT_OCCLUSION = "rejectOcclusion";

    private TfaceConfig() {
    }

    static List<ProviderConfigProperty> properties() {
        return List.of(
                property(SERVICE_URL, "Service URL", "External face recognition service endpoint, e.g. https://tface.utc.uz/verify",
                        ProviderConfigProperty.STRING_TYPE, null),
                property(USERNAME, "Basic Auth Username", "Username for service authentication.",
                        ProviderConfigProperty.STRING_TYPE, null),
                property(PASSWORD, "Basic Auth Password", "Password for service authentication.",
                        ProviderConfigProperty.PASSWORD, null),
                property(PHOTO_FIELD, "Photo Field Name",
                        "Name of the JSON field the service expects the base64 JPEG in. Confirmed against the live "
                                + "service: \"image\" returns a match, every other name answers 400 \"No face data "
                                + "detected.\" even for a photo that clearly has one.",
                        ProviderConfigProperty.STRING_TYPE, "image"),
                property(MIN_SIMILARITY, "Min Similarity", "Minimum face match score (0.0-1.0). Set negative to disable.",
                        ProviderConfigProperty.STRING_TYPE, "0.75"),
                property(MIN_LIVENESS, "Min Liveness Score", "Minimum score for liveness detection (0.0-1.0). Set negative to disable.",
                        ProviderConfigProperty.STRING_TYPE, "0.5"),
                property(MIN_DEEPFAKE, "Min Deepfake Score", "Minimum score for deepfake detection (0.0-1.0). Set negative to disable.",
                        ProviderConfigProperty.STRING_TYPE, "0.5"),
                property(REJECT_OCCLUSION, "Reject Occlusion/Mask", "Reject faces with masks or occlusions.",
                        ProviderConfigProperty.BOOLEAN_TYPE, "false")
        );
    }

    /**
     * Admin-console execution config wins when set; otherwise falls back to the
     * container's environment (the .env values docker-compose passes in), so a
     * local/dev deployment works without re-entering the service config per flow.
     */
    static String value(Map<String, String> config, String configKey, String envVar, String defaultValue) {
        String configured = config.get(configKey);
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        String fromEnv = System.getenv(envVar);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        return defaultValue;
    }

    private static ProviderConfigProperty property(String name, String label, String helpText, String type, String defaultValue) {
        ProviderConfigProperty property = new ProviderConfigProperty();
        property.setName(name);
        property.setLabel(label);
        property.setHelpText(helpText);
        property.setType(type);
        property.setDefaultValue(defaultValue);
        return property;
    }
}
