package ec.gob.sumak.keycloak.session;

import java.util.List;
import org.keycloak.Config;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderConfigProperty;
import org.keycloak.provider.ProviderConfigurationBuilder;

/**
 * Registers the "SUMAK single session" authenticator (SCRUM-261). The protected client id is a
 * per-flow configuration property, so nothing environment specific is compiled in.
 */
public final class SingleSessionAuthenticatorFactory implements AuthenticatorFactory {
  public static final String PROVIDER_ID = "sumak-single-session";
  public static final String CONFIG_CLIENT_ID = "client_id";

  private static final List<ProviderConfigProperty> CONFIG =
      ProviderConfigurationBuilder.create()
          .property()
          .name(CONFIG_CLIENT_ID)
          .label("Protected client id")
          .helpText(
              "Client whose sessions are limited to one per user. Sign-ins through any other"
                  + " client pass through untouched.")
          .type(ProviderConfigProperty.STRING_TYPE)
          .add()
          .build();

  private static final Requirement[] REQUIREMENTS = {Requirement.REQUIRED, Requirement.DISABLED};

  private static final SingleSessionAuthenticator INSTANCE = new SingleSessionAuthenticator();

  @Override
  public String getId() {
    return PROVIDER_ID;
  }

  @Override
  public String getDisplayType() {
    return "SUMAK single session";
  }

  @Override
  public String getReferenceCategory() {
    return "sumak-single-session";
  }

  @Override
  public boolean isConfigurable() {
    return true;
  }

  @Override
  public Requirement[] getRequirementChoices() {
    return REQUIREMENTS;
  }

  @Override
  public boolean isUserSetupAllowed() {
    return false;
  }

  @Override
  public String getHelpText() {
    return "Allows one session per user for the configured client; asks the user before ending the"
        + " other one.";
  }

  @Override
  public List<ProviderConfigProperty> getConfigProperties() {
    return CONFIG;
  }

  @Override
  public Authenticator create(KeycloakSession session) {
    return INSTANCE;
  }

  @Override
  public void init(Config.Scope config) {
    // Nothing to read at boot: everything comes from the flow configuration.
  }

  @Override
  public void postInit(KeycloakSessionFactory factory) {
    // No post-initialisation.
  }

  @Override
  public void close() {
    // No resources.
  }
}
