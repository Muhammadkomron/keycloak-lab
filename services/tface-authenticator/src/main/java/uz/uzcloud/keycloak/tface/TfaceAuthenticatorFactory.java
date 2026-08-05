package uz.uzcloud.keycloak.tface;

import org.keycloak.Config;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderConfigProperty;

import java.util.List;

public class TfaceAuthenticatorFactory implements AuthenticatorFactory {

    public static final String PROVIDER_ID = "tface-authenticator";

    private static final TfaceAuthenticator SINGLETON = new TfaceAuthenticator();

    @Override
    public String getId() {
        return PROVIDER_ID;
    }

    @Override
    public String getDisplayType() {
        return "TFace (face recognition)";
    }

    @Override
    public String getReferenceCategory() {
        return "face";
    }

    @Override
    public boolean isConfigurable() {
        return true;
    }

    @Override
    public AuthenticationExecutionModel.Requirement[] getRequirementChoices() {
        return new AuthenticationExecutionModel.Requirement[]{
                AuthenticationExecutionModel.Requirement.REQUIRED,
                AuthenticationExecutionModel.Requirement.ALTERNATIVE,
                AuthenticationExecutionModel.Requirement.DISABLED
        };
    }

    @Override
    public boolean isUserSetupAllowed() {
        return false;
    }

    @Override
    public String getHelpText() {
        return "Captures a camera frame and verifies it against the TFace service. As a first factor it "
                + "identifies the user by the matched PINFL; after a user is known it checks the frame against "
                + "that user's 'pinfl' attribute.";
    }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        return TfaceConfig.properties();
    }

    @Override
    public Authenticator create(KeycloakSession session) {
        return SINGLETON;
    }

    @Override
    public void init(Config.Scope config) {
    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {
    }

    @Override
    public void close() {
    }
}
