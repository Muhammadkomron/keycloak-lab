package uz.uzcloud.keycloak.eimzo;

import org.keycloak.provider.ProviderConfigProperty;

import java.util.List;
import java.util.Map;

/** Admin-console config keys for the E-IMZO authenticator, and their env fallbacks. */
final class EimzoConfig {

    static final String SERVER_URL = "eimzoServerUrl";
    static final String SITE_HOST = "eimzoSiteHost";
    static final String API_KEYS = "eimzoApiKeys";
    static final String ALLOW_UNVERIFIED = "eimzoAllowUnverified";

    /**
     * Published in the E-IMZO integration docs for anyone developing locally, so
     * they are not a secret and a fresh checkout can reach the desktop app without
     * anyone filing for a key. A real domain needs its own key from the E-IMZO side.
     */
    static final String DEFAULT_API_KEYS =
            "localhost,96D0C1491615C82B9A54D9989779DF825B690748224C2B04F500F370D51827CE2644D8D4A82C18184D73AB8530BB8ED537269603F61DB0D03D2104ABF789970B,"
                    + "127.0.0.1,A7BCFA5D490B351BE0754130DF03A068F855DB4333D43921125B9CF2670EF6A40370C646B90401955E1F7BC9CDBF59CE0B2C5467D820BE189C845D0B79CFC96F";

    private EimzoConfig() {
    }

    static List<ProviderConfigProperty> properties() {
        return List.of(
                property(SERVER_URL, "E-IMZO-SERVER URL",
                        "Base URL of E-IMZO-SERVER, e.g. http://e-imzo-server:8080. It issues the challenge and is the "
                                + "only thing that actually verifies the signature, the certificate chain and the "
                                + "revocation status. Leave blank only together with the unverified switch below.",
                        ProviderConfigProperty.STRING_TYPE, null),
                property(SITE_HOST, "Site Host",
                        "Domain the user is signing in to, sent as the Host header on /backend/auth. E-IMZO-SERVER "
                                + "matches it against the API key the page used.",
                        ProviderConfigProperty.STRING_TYPE, null),
                property(API_KEYS, "E-IMZO API Keys",
                        "Comma-separated domain,key pairs the login page installs before talking to the desktop app. "
                                + "Defaults to the localhost pair from the E-IMZO docs, which only works when the page "
                                + "is served from localhost.",
                        ProviderConfigProperty.STRING_TYPE, DEFAULT_API_KEYS),
                property(ALLOW_UNVERIFIED, "Allow unverified sign-in (TEST ONLY)",
                        "With no E-IMZO-SERVER to verify against, accept the certificate the browser reports and log the "
                                + "user in on that alone. This is not authentication: anyone who can post the form can "
                                + "claim any PINFL. It exists so the page and the desktop app can be wired up before "
                                + "E-IMZO-SERVER is reachable. Off by default, and the login page says so on screen.",
                        ProviderConfigProperty.BOOLEAN_TYPE, "false")
        );
    }

    /**
     * Admin-console execution config wins when set; otherwise falls back to the
     * container's environment, so a deployment works without re-entering the
     * service config on every flow.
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
