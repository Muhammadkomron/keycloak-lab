package uz.uzcloud.keycloak.eimzo;

import org.keycloak.Config;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderConfigProperty;

import java.util.List;

public class EimzoAuthenticatorFactory implements AuthenticatorFactory {

    public static final String PROVIDER_ID = "eimzo-authenticator";

    private static final EimzoAuthenticator SINGLETON = new EimzoAuthenticator();

    @Override
    public String getId() {
        return PROVIDER_ID;
    }

    @Override
    public String getDisplayType() {
        return "E-IMZO (digital signature)";
    }

    @Override
    public String getReferenceCategory() {
        return "eimzo";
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
        return "Signs a challenge with the user's E-IMZO key and verifies it through E-IMZO-SERVER. As a first "
                + "factor the PINFL in the certificate identifies the user; after a user is known the certificate "
                + "has to match that user's 'pinfl' attribute. Requires E-IMZO installed on the user's machine.";
    }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        return EimzoConfig.properties();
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
