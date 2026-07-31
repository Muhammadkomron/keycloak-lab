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
 * Second-factor OTP step: runs after the user is already known (e.g. after a
 * Username Password Form execution earlier in the flow). For phone-only login
 * with no password at all, see {@link SmsLoginAuthenticator} instead.
 */
public class SmsOtpAuthenticator implements Authenticator {

    private static final Logger LOG = Logger.getLogger(SmsOtpAuthenticator.class);

    private static final String AUTH_NOTE_CODE = "sms_otp_code";
    private static final String AUTH_NOTE_EXPIRES_AT = "sms_otp_expires_at";
    private static final String AUTH_NOTE_ATTEMPTS = "sms_otp_attempts";
    private static final int MAX_ATTEMPTS = 3;

    @Override
    public void authenticate(AuthenticationFlowContext context) {
        UserModel user = context.getUser();
        String phoneNumber = user != null ? user.getFirstAttribute(SmsOtpSupport.PHONE_NUMBER_ATTRIBUTE) : null;

        if (phoneNumber == null || phoneNumber.isBlank()) {
            LOG.warnf("User %s has no phone number set, cannot send OTP", user == null ? "?" : user.getUsername());
            context.getEvent().error("sms_otp_no_phone_number");
            context.failure(AuthenticationFlowError.INVALID_USER, context.form()
                    .setError("smsOtpNoPhoneNumber")
                    .createErrorPage(Response.Status.BAD_REQUEST));
            return;
        }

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
            LOG.error("Failed to send SMS OTP", e);
            context.failure(AuthenticationFlowError.INTERNAL_ERROR, context.form()
                    .setError("smsOtpSendFailed")
                    .createErrorPage(Response.Status.INTERNAL_SERVER_ERROR));
            return;
        }

        context.challenge(context.form().createForm("login-sms-otp.ftl"));
    }

    @Override
    public void action(AuthenticationFlowContext context) {
        AuthenticationSessionModel authSession = context.getAuthenticationSession();
        MultivaluedMap<String, String> formData = context.getHttpRequest().getDecodedFormParameters();

        if (formData.containsKey("resend")) {
            authenticate(context);
            return;
        }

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
                context.getEvent().error("sms_otp_max_attempts");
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
        context.success();
    }

    @Override
    public boolean requiresUser() {
        return true;
    }

    @Override
    public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
        String phoneNumber = user.getFirstAttribute(SmsOtpSupport.PHONE_NUMBER_ATTRIBUTE);
        return phoneNumber != null && !phoneNumber.isBlank();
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
