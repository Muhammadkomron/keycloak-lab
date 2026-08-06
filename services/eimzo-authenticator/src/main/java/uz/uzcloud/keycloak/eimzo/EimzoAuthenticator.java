package uz.uzcloud.keycloak.eimzo;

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

import java.util.Map;
import java.util.UUID;

/**
 * Login with an E-IMZO digital signature.
 *
 * The page asks the E-IMZO desktop app for the user's keys, has the chosen one
 * sign a challenge, and posts the resulting PKCS#7 back here. E-IMZO-SERVER checks
 * the signature and the certificate; the PINFL in that certificate identifies the
 * Keycloak user, exactly as the face authenticator does with the PINFL TFace returns.
 *
 * Works in both positions of a flow: as a first factor the certificate picks the
 * user, and when a user is already known the certificate has to be theirs.
 */
public class EimzoAuthenticator implements Authenticator {

    private static final Logger LOG = Logger.getLogger(EimzoAuthenticator.class);

    /** Keycloak user attribute holding the person's PINFL -- shared with the face login. */
    static final String PINFL_ATTRIBUTE = "pinfl";

    static final String AUTH_NOTE_CHALLENGE = "eimzo_challenge";

    /** A PKCS#7 with a certificate chain, comfortably under any real signature. */
    private static final int MAX_PKCS7_CHARS = 128 * 1024;

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        Map<String, String> config = configOf(context);
        EimzoClient client = client(config);

        String challenge;
        if (client.configured()) {
            try {
                challenge = client.challenge();
            } catch (EimzoException e) {
                LOG.error("Could not get a challenge from E-IMZO-SERVER", e);
                context.failure(AuthenticationFlowError.INTERNAL_ERROR, context.form()
                        .setError("eimzoServiceUnavailable")
                        .createErrorPage(Response.Status.INTERNAL_SERVER_ERROR));
                return;
            }
        } else if (unverifiedAllowed(config)) {
            // Our own challenge is only a nonce for the page: with no E-IMZO-SERVER
            // there is nothing that can check the signature over it.
            challenge = UUID.randomUUID().toString();
            LOG.warnf("E-IMZO unverified test mode: no server URL configured, realm %s will accept "
                    + "whatever certificate the browser reports", context.getRealm().getName());
        } else {
            LOG.error("E-IMZO authenticator has no server URL and unverified sign-in is off");
            context.failure(AuthenticationFlowError.INTERNAL_ERROR, context.form()
                    .setError("eimzoNotConfigured")
                    .createErrorPage(Response.Status.INTERNAL_SERVER_ERROR));
            return;
        }

        context.getAuthenticationSession().setAuthNote(AUTH_NOTE_CHALLENGE, challenge);
        context.challenge(form(context, config, challenge).createForm("login-eimzo.ftl"));
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        Map<String, String> config = configOf(context);
        String challenge = context.getAuthenticationSession().getAuthNote(AUTH_NOTE_CHALLENGE);
        if (challenge == null) {
            challengeAgain(context, config, "eimzoChallengeExpired");
            return;
        }

        String pkcs7 = context.getHttpRequest().getDecodedFormParameters().getFirst("pkcs7");
        if (pkcs7 == null || pkcs7.isBlank() || pkcs7.length() > MAX_PKCS7_CHARS) {
            challengeAgain(context, config, "eimzoSignatureRequired");
            return;
        }

        String pinfl;
        EimzoClient client = client(config);
        if (client.configured()) {
            JsonNode certificate;
            try {
                certificate = client.auth(pkcs7, context.getConnection().getRemoteAddr());
            } catch (EimzoException e) {
                LOG.error("E-IMZO-SERVER rejected the signature", e);
                challengeAgain(context, config, "eimzoSignatureRejected");
                return;
            }
            pinfl = pinflOf(certificate);
        } else if (unverifiedAllowed(config)) {
            // Nothing here is verified. The browser is simply believed, which is why
            // this path is behind an explicit switch and says so on the page.
            String subject = context.getHttpRequest().getDecodedFormParameters().getFirst("subject");
            pinfl = EimzoPinfl.fromSubject(subject);
            LOG.warnf("E-IMZO unverified test mode: trusting the browser-reported subject %s", subject);
        } else {
            challengeAgain(context, config, "eimzoNotConfigured");
            return;
        }

        if (pinfl == null) {
            LOG.warn("The E-IMZO certificate carries no PINFL");
            challengeAgain(context, config, "eimzoNoPinfl");
            return;
        }

        UserModel user = context.getUser();
        if (user != null) {
            String knownPinfl = user.getFirstAttribute(PINFL_ATTRIBUTE);
            if (!pinfl.equals(knownPinfl)) {
                LOG.warnf("E-IMZO certificate is for PINFL %s but user %s is %s", pinfl, user.getUsername(), knownPinfl);
                challengeAgain(context, config, "eimzoWrongUser");
                return;
            }
            context.success();
            return;
        }

        UserModel matched = context.getSession().users()
                .searchForUserByUserAttributeStream(context.getRealm(), PINFL_ATTRIBUTE, pinfl)
                .filter(UserModel::isEnabled)
                .findFirst()
                .orElse(null);
        if (matched == null) {
            LOG.warnf("No enabled user found for PINFL %s", pinfl);
            challengeAgain(context, config, "eimzoUserNotFound");
            return;
        }

        context.setUser(matched);
        context.success();
    }

    /** The subject comes back keyed by raw OID, the same shape the browser reports. */
    private static String pinflOf(JsonNode certificate) {
        JsonNode subject = certificate.get("subjectName");
        if (subject == null || subject.isNull()) {
            return null;
        }
        JsonNode pinfl = subject.get(EimzoPinfl.PINFL_OID);
        return pinfl == null || pinfl.isNull() ? null : EimzoPinfl.valid(pinfl.asText());
    }

    /**
     * A fresh challenge on every redraw: E-IMZO-SERVER burns the old one on the
     * failed attempt, so reusing it would fail a second time for the wrong reason.
     */
    private void challengeAgain(AuthenticationFlowContext context, Map<String, String> config, String errorKey) {
        EimzoClient client = client(config);
        String challenge;
        try {
            challenge = client.configured() ? client.challenge() : UUID.randomUUID().toString();
        } catch (EimzoException e) {
            LOG.error("Could not get a fresh challenge from E-IMZO-SERVER", e);
            context.failure(AuthenticationFlowError.INTERNAL_ERROR, context.form()
                    .setError("eimzoServiceUnavailable")
                    .createErrorPage(Response.Status.INTERNAL_SERVER_ERROR));
            return;
        }
        context.getAuthenticationSession().setAuthNote(AUTH_NOTE_CHALLENGE, challenge);
        context.challenge(form(context, config, challenge).setError(errorKey).createForm("login-eimzo.ftl"));
    }

    private org.keycloak.forms.login.LoginFormsProvider form(AuthenticationFlowContext context,
                                                             Map<String, String> config, String challenge) {
        return context.form()
                .setAttribute("eimzoChallenge", challenge)
                .setAttribute("eimzoApiKeys", EimzoConfig.value(config, EimzoConfig.API_KEYS,
                        "EIMZO_API_KEYS", EimzoConfig.DEFAULT_API_KEYS))
                .setAttribute("eimzoUnverified", !client(config).configured() && unverifiedAllowed(config));
    }

    private static EimzoClient client(Map<String, String> config) {
        return new EimzoClient(
                EimzoConfig.value(config, EimzoConfig.SERVER_URL, "EIMZO_SERVER_URL", null),
                EimzoConfig.value(config, EimzoConfig.SITE_HOST, "EIMZO_SITE_HOST", null));
    }

    private static boolean unverifiedAllowed(Map<String, String> config) {
        return Boolean.parseBoolean(EimzoConfig.value(config, EimzoConfig.ALLOW_UNVERIFIED,
                "EIMZO_ALLOW_UNVERIFIED", "false"));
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
