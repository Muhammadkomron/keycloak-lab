package uz.uzcloud.keycloak.smsauth;

import org.keycloak.provider.ProviderConfigProperty;

import java.security.SecureRandom;
import java.util.List;
import java.util.Map;

/**
 * Shared gateway config keys/lookup and OTP generation used by both the
 * second-factor (SmsOtpAuthenticator) and phone-only (SmsLoginAuthenticator) providers.
 */
final class SmsOtpSupport {

    static final String CONFIG_GATEWAY_URL = "smsGatewayUrl";
    static final String CONFIG_USERNAME = "smsUsername";
    static final String CONFIG_PASSWORD = "smsPassword";
    static final String CONFIG_SMSC = "smsSmsc";
    static final String CONFIG_FROM = "smsFrom";
    static final String CONFIG_OTP_LENGTH = "otpLength";
    static final String CONFIG_OTP_TTL_SECONDS = "otpTtlSeconds";

    static final String PHONE_NUMBER_ATTRIBUTE = "phoneNumber";

    private SmsOtpSupport() {
    }

    static List<ProviderConfigProperty> configProperties() {
        return List.of(
                property(CONFIG_GATEWAY_URL, "SMS Gateway URL",
                        "Base URL of the sendsms endpoint, e.g. http://185.74.5.117:13002/cgi-bin/sendsms",
                        ProviderConfigProperty.STRING_TYPE, null),
                property(CONFIG_USERNAME, "Gateway Username", "Username for the SMS gateway.",
                        ProviderConfigProperty.STRING_TYPE, null),
                property(CONFIG_PASSWORD, "Gateway Password", "Password for the SMS gateway.",
                        ProviderConfigProperty.PASSWORD, null),
                property(CONFIG_SMSC, "SMSC", "SMSC identifier configured on the gateway.",
                        ProviderConfigProperty.STRING_TYPE, "smsc1"),
                property(CONFIG_FROM, "Sender ID", "Sender ID/number shown to recipients.",
                        ProviderConfigProperty.STRING_TYPE, "6100"),
                property(CONFIG_OTP_LENGTH, "OTP Length", "Number of digits in the generated code.",
                        ProviderConfigProperty.STRING_TYPE, "6"),
                property(CONFIG_OTP_TTL_SECONDS, "OTP TTL (seconds)", "How long a generated code remains valid.",
                        ProviderConfigProperty.STRING_TYPE, "300")
        );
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

    /**
     * Admin-console execution config wins when set; otherwise falls back to the
     * container's environment (e.g. the .env values docker-compose passes in),
     * so a local/dev deployment works without re-entering the gateway config per flow.
     */
    static String configValue(Map<String, String> config, String configKey, String envVar, String defaultValue) {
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

    static int configInt(Map<String, String> config, String key, int defaultValue) {
        try {
            return Integer.parseInt(config.getOrDefault(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    static void sendCode(Map<String, String> config, String phoneNumber, String code) throws SmsGatewayException {
        SmsGatewayClient client = new SmsGatewayClient(
                configValue(config, CONFIG_GATEWAY_URL, "SMS_GATEWAY_URL", null),
                configValue(config, CONFIG_USERNAME, "SMS_GATEWAY_USERNAME", null),
                configValue(config, CONFIG_PASSWORD, "SMS_GATEWAY_PASSWORD", null),
                configValue(config, CONFIG_SMSC, "SMS_GATEWAY_SMSC", "smsc1"),
                configValue(config, CONFIG_FROM, "SMS_GATEWAY_FROM", "6100")
        );
        client.send(phoneNumber, "Your verification code is " + code);
    }

    static String generateCode(int length) {
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    static long parseLong(String value) {
        try {
            return value == null ? 0L : Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    static int parseInt(String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
