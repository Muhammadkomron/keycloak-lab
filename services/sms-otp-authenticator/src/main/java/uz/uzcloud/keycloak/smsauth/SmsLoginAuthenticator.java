package uz.uzcloud.keycloak.smsauth;

import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.AuthenticationFlowError;
import org.keycloak.authentication.Authenticator;
import org.keycloak.models.AuthenticatorConfigModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.sessions.AuthenticationSessionModel;

import java.util.Map;

/**
 * First-factor, password-less login: collects a phone number, looks up the
 * matching user, then sends and verifies an OTP over SMS -- no username or
 * password step at all. Intended as the sole execution in its own flow
 * (not layered under Username Password Form).
 */
public class SmsLoginAuthenticator implements Authenticator {

    private static final Logger LOG = Logger.getLogger(SmsLoginAuthenticator.class);

    private static final String AUTH_NOTE_PHASE = "sms_login_phase";
    private static final String PHASE_CODE = "code";

    private static final String AUTH_NOTE_CODE = "sms_login_code";
    private static final String AUTH_NOTE_EXPIRES_AT = "sms_login_expires_at";
    private static final String AUTH_NOTE_ATTEMPTS = "sms_login_attempts";
    private static final int MAX_ATTEMPTS = 3;

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        context.getAuthenticationSession().removeAuthNote(AUTH_NOTE_PHASE);
        context.challenge(context.form().createForm("login-sms-phone.ftl"));
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        String phase = context.getAuthenticationSession().getAuthNote(AUTH_NOTE_PHASE);
        if (PHASE_CODE.equals(phase)) {
            handleCodeSubmission(context);
        } else {
            handlePhoneSubmission(context);
        }
    }

    private void handlePhoneSubmission(AuthenticationFlowContext context) {
        MultivaluedMap<String, String> formData = context.getHttpRequest().getDecodedFormParameters();
        String phone = formData.getFirst("phone");
        // Stored phoneNumber attributes are digits-only; normalize submitted input
        // the same way so "+998 99 870 51 91" matches a stored "998998705191".
        String normalizedPhone = PhoneNumbers.normalize(phone);

        if (normalizedPhone == null) {
            context.challenge(context.form()
                    .setError("smsLoginPhoneRequired")
                    .createForm("login-sms-phone.ftl"));
            return;
        }

        Map<String, String> config = configOf(context);
        String allowedPrefixes = SmsOtpSupport.configValue(
                config, SmsOtpSupport.CONFIG_ALLOWED_PREFIXES, "SMS_ALLOWED_PREFIXES",
                SmsOtpSupport.DEFAULT_ALLOWED_PREFIXES);
        if (!PhoneNumbers.prefixAllowed(normalizedPhone, allowedPrefixes)) {
            LOG.warnf("Operator code %s is not in the allowed list (%s)",
                    PhoneNumbers.operatorCode(normalizedPhone), allowedPrefixes);
            context.challenge(context.form()
                    .setError("smsLoginPrefixNotAllowed")
                    .createForm("login-sms-phone.ftl"));
            return;
        }

        UserModel user = context.getSession().users()
                .searchForUserByUserAttributeStream(context.getRealm(), SmsOtpSupport.PHONE_NUMBER_ATTRIBUTE, normalizedPhone)
                .filter(UserModel::isEnabled)
                .findFirst()
                .orElse(null);

        if (user == null) {
            LOG.warnf("No enabled user found for phone number %s", normalizedPhone);
            context.challenge(context.form()
                    .setError("smsLoginUserNotFound")
                    .createForm("login-sms-phone.ftl"));
            return;
        }

        context.setUser(user);
        context.getAuthenticationSession().setAuthNote(AUTH_NOTE_PHASE, PHASE_CODE);
        sendCodeAndChallenge(context, user);
    }

    private void handleCodeSubmission(AuthenticationFlowContext context) {
        MultivaluedMap<String, String> formData = context.getHttpRequest().getDecodedFormParameters();
        UserModel user = context.getUser();

        if (formData.containsKey("resend")) {
            sendCodeAndChallenge(context, user);
            return;
        }

        AuthenticationSessionModel authSession = context.getAuthenticationSession();
        String submittedCode = formData.getFirst("code");
        String expectedCode = authSession.getAuthNote(AUTH_NOTE_CODE);
        long expiresAt = SmsOtpSupport.parseLong(authSession.getAuthNote(AUTH_NOTE_EXPIRES_AT));
        int attempts = SmsOtpSupport.parseInt(authSession.getAuthNote(AUTH_NOTE_ATTEMPTS)) + 1;
        authSession.setAuthNote(AUTH_NOTE_ATTEMPTS, String.valueOf(attempts));

        if (expectedCode == null || System.currentTimeMillis() > expiresAt) {
            context.challenge(context.form()
                    .setError("smsOtpExpired")
                    .createForm("login-sms-otp.ftl"));
            return;
        }

        if (!expectedCode.equals(submittedCode)) {
            if (attempts >= MAX_ATTEMPTS) {
                context.getEvent().error("sms_login_max_attempts");
                context.failure(AuthenticationFlowError.INVALID_CREDENTIALS, context.form()
                        .setError("smsOtpTooManyAttempts")
                        .createErrorPage(Response.Status.FORBIDDEN));
                return;
            }
            context.challenge(context.form()
                    .setError("smsOtpInvalid")
                    .createForm("login-sms-otp.ftl"));
            return;
        }

        authSession.removeAuthNote(AUTH_NOTE_CODE);
        authSession.removeAuthNote(AUTH_NOTE_EXPIRES_AT);
        authSession.removeAuthNote(AUTH_NOTE_ATTEMPTS);
        authSession.removeAuthNote(AUTH_NOTE_PHASE);
        context.success();
    }

    private void sendCodeAndChallenge(AuthenticationFlowContext context, UserModel user) {
        String phoneNumber = user.getFirstAttribute(SmsOtpSupport.PHONE_NUMBER_ATTRIBUTE);
        Map<String, String> config = configOf(context);
        String code = SmsOtpSupport.generateCode(SmsOtpSupport.configInt(config, SmsOtpSupport.CONFIG_OTP_LENGTH, 6));
        int ttlSeconds = SmsOtpSupport.configInt(config, SmsOtpSupport.CONFIG_OTP_TTL_SECONDS, 300);

        AuthenticationSessionModel authSession = context.getAuthenticationSession();
        authSession.setAuthNote(AUTH_NOTE_CODE, code);
        authSession.setAuthNote(AUTH_NOTE_EXPIRES_AT, String.valueOf(System.currentTimeMillis() + ttlSeconds * 1000L));
        authSession.setAuthNote(AUTH_NOTE_ATTEMPTS, "0");

        try {
            SmsOtpSupport.sendCode(config, phoneNumber, code);
        } catch (SmsGatewayException e) {
            LOG.error("Failed to send SMS login code", e);
            context.failure(AuthenticationFlowError.INTERNAL_ERROR, context.form()
                    .setError("smsOtpSendFailed")
                    .createErrorPage(Response.Status.INTERNAL_SERVER_ERROR));
            return;
        }

        context.challenge(context.form().createForm("login-sms-otp.ftl"));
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

    private static Map<String, String> configOf(AuthenticationFlowContext context) {
        AuthenticatorConfigModel configModel = context.getAuthenticatorConfig();
        return configModel != null && configModel.getConfig() != null ? configModel.getConfig() : Map.of();
    }
}
