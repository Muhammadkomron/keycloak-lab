package uz.uzcloud.keycloak.tface;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.models.AuthenticatorConfigModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;

import java.util.Base64;
import java.util.Map;

/**
 * Face login against the TFace service. Works in both positions of a flow:
 *
 *  - no user yet (first factor): the frame is sent on its own, and the PINFL the
 *    service matches it to identifies the Keycloak user.
 *  - user already known (second factor): the response has to come back carrying
 *    that user's PINFL.
 */
public class TfaceAuthenticator implements Authenticator {

    private static final Logger LOG = Logger.getLogger(TfaceAuthenticator.class);

    /** Keycloak user attribute holding the person's PINFL. */
    static final String PINFL_ATTRIBUTE = "pinfl";

    /**
     * TFace returns the PINFL under a JSON key called "inn" -- a 14-digit PINFL,
     * not a 9-digit tax number. That is the service's contract, so the key stays
     * as-is while everything on our side is named for what the value really is.
     */
    private static final String RESPONSE_PINFL_FIELD = "inn";

    /** ~2MB of base64 is far more than the downscaled frame the login page sends. */
    private static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        context.challenge(context.form().createForm("login-tface.ftl"));
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        String photo = context.getHttpRequest().getDecodedFormParameters().getFirst("photo");
        byte[] jpeg = decodeDataUrl(photo);
        if (jpeg == null) {
            challengeAgain(context, "tfacePhotoRequired");
            return;
        }

        Map<String, String> config = configOf(context);
        UserModel user = context.getUser();
        String knownPinfl = user == null ? null : user.getFirstAttribute(PINFL_ATTRIBUTE);
        if (user != null && knownPinfl == null) {
            LOG.warnf("User %s has no '%s' attribute, cannot verify by face", user.getUsername(), PINFL_ATTRIBUTE);
            challengeAgain(context, "tfaceNoPinfl");
            return;
        }

        JsonNode response;
        try {
            response = client(config).verify(jpeg);
        } catch (TfaceException e) {
            LOG.error("TFace verification call failed", e);
            context.failure(AuthenticationFlowError.INTERNAL_ERROR, context.form()
                    .setError("tfaceServiceUnavailable")
                    .createErrorPage(Response.Status.INTERNAL_SERVER_ERROR));
            return;
        }

        String rejection = TfacePolicy.reject(
                doubleValue(response, "similarity"), configDouble(config, TfaceConfig.MIN_SIMILARITY, 0.75),
                doubleValue(response, "livenessScore"), configDouble(config, TfaceConfig.MIN_LIVENESS, 0.5),
                doubleValue(response, "deepfakeScore"), configDouble(config, TfaceConfig.MIN_DEEPFAKE, 0.5),
                Boolean.parseBoolean(config.get(TfaceConfig.REJECT_OCCLUSION)),
                textValue(response, "faceOcclusion"), textValue(response, "mask"));
        if (rejection != null) {
            LOG.warnf("TFace rejected the frame (%s): similarity=%s liveness=%s/%s deepfake=%s/%s occlusion=%s",
                    rejection, response.path("similarity"),
                    response.path("liveness"), response.path("livenessScore"),
                    response.path("deepfake"), response.path("deepfakeScore"),
                    response.path("faceOcclusion"));
            challengeAgain(context, rejection);
            return;
        }

        String matchedPinfl = textValue(response, RESPONSE_PINFL_FIELD);
        if (matchedPinfl == null || matchedPinfl.isBlank()) {
            challengeAgain(context, "tfaceNoMatch");
            return;
        }

        if (user != null) {
            if (!matchedPinfl.equals(knownPinfl)) {
                LOG.warnf("TFace matched PINFL %s but user %s is %s", matchedPinfl, user.getUsername(), knownPinfl);
                challengeAgain(context, "tfaceNoMatch");
                return;
            }
            context.success();
            return;
        }

        UserModel matched = context.getSession().users()
                .searchForUserByUserAttributeStream(context.getRealm(), PINFL_ATTRIBUTE, matchedPinfl)
                .filter(UserModel::isEnabled)
                .findFirst()
                .orElse(null);
        if (matched == null) {
            LOG.warnf("No enabled user found for matched PINFL %s", matchedPinfl);
            challengeAgain(context, "tfaceUserNotFound");
            return;
        }

        context.setUser(matched);
        context.success();
    }

    private void challengeAgain(AuthenticationFlowContext context, String errorKey) {
        context.challenge(context.form().setError(errorKey).createForm("login-tface.ftl"));
    }

    /** Accepts the "data:image/jpeg;base64,..." value the login page posts. */
    private static byte[] decodeDataUrl(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_PHOTO_BYTES) {
            return null;
        }
        int comma = value.indexOf(',');
        try {
            byte[] decoded = Base64.getMimeDecoder().decode(comma < 0 ? value : value.substring(comma + 1));
            return decoded.length == 0 ? null : decoded;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static TfaceClient client(Map<String, String> config) {
        return new TfaceClient(
                TfaceConfig.value(config, TfaceConfig.SERVICE_URL, "TFACE_URL", null),
                TfaceConfig.value(config, TfaceConfig.USERNAME, "TFACE_USERNAME", null),
                TfaceConfig.value(config, TfaceConfig.PASSWORD, "TFACE_PASSWORD", null),
                TfaceConfig.value(config, TfaceConfig.PHOTO_FIELD, "TFACE_PHOTO_FIELD", "image"));
    }

    private static Double doubleValue(JsonNode response, String field) {
        JsonNode node = response.get(field);
        return node == null || node.isNull() ? null : node.asDouble();
    }

    private static String textValue(JsonNode response, String field) {
        JsonNode node = response.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    private static double configDouble(Map<String, String> config, String key, double defaultValue) {
        try {
            String value = config.get(key);
            return value == null || value.isBlank() ? defaultValue : Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static Map<String, String> configOf(AuthenticationFlowContext context) {
        AuthenticatorConfigModel configModel = context.getAuthenticatorConfig();
        return configModel != null && configModel.getConfig() != null ? configModel.getConfig() : Map.of();
    }

    @Override
    public boolean requiresUser() {
        return false;
    }

    @Override
    public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
        return true;
    }

    @Override
    public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {
    }

    @Override
    public void close() {
    }
}
