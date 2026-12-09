package ec.gob.sumak.keycloak.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.events.EventBuilder;
import org.keycloak.events.EventType;
import org.keycloak.forms.login.LoginFormsProvider;
import org.keycloak.http.HttpRequest;
import org.keycloak.models.AuthenticatedClientSessionModel;
import org.keycloak.models.AuthenticatorConfigModel;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.models.UserSessionProvider;
import org.keycloak.services.managers.AuthenticationManager;
import org.keycloak.sessions.AuthenticationSessionModel;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class SingleSessionAuthenticatorTest {
  private final SingleSessionAuthenticator authenticator = new SingleSessionAuthenticator();
  private AuthenticationFlowContext context;
  private ClientModel client;
  private UserSessionProvider sessions;
  private LoginFormsProvider form;
  private EventBuilder event;
  private HttpRequest request;
  private final MultivaluedHashMap<String, String> posted = new MultivaluedHashMap<>();

  @BeforeEach
  void setUp() {
    context = mock(AuthenticationFlowContext.class);
    client = mock(ClientModel.class);
    when(client.getId()).thenReturn("internal-id");
    when(client.getClientId()).thenReturn("admin-client");
    var authSession = mock(AuthenticationSessionModel.class);
    when(authSession.getClient()).thenReturn(client);
    when(context.getAuthenticationSession()).thenReturn(authSession);
    var config = new AuthenticatorConfigModel();
    config.setConfig(Map.of(SingleSessionAuthenticatorFactory.CONFIG_CLIENT_ID, "admin-client"));
    when(context.getAuthenticatorConfig()).thenReturn(config);
    var keycloak = mock(KeycloakSession.class);
    sessions = mock(UserSessionProvider.class);
    when(keycloak.sessions()).thenReturn(sessions);
    when(context.getSession()).thenReturn(keycloak);
    when(context.getRealm()).thenReturn(mock(RealmModel.class));
    when(context.getUser()).thenReturn(mock(UserModel.class));
    form = mock(LoginFormsProvider.class, RETURNS_SELF);
    when(form.createForm(SingleSessionAuthenticator.TEMPLATE)).thenReturn(mock(Response.class));
    when(context.form()).thenReturn(form);
    event = mock(EventBuilder.class, RETURNS_SELF);
    when(context.getEvent()).thenReturn(event);
    when(event.clone()).thenReturn(event);
    request = mock(HttpRequest.class);
    when(request.getDecodedFormParameters()).thenReturn(posted);
    when(context.getHttpRequest()).thenReturn(request);
  }

  private UserSessionModel sessionWithClient(boolean forThisClient) {
    var userSession = mock(UserSessionModel.class);
    when(userSession.getUser()).thenReturn(mock(UserModel.class));
    when(userSession.getAuthenticatedClientSessionByClient("internal-id"))
        .thenReturn(forThisClient ? mock(AuthenticatedClientSessionModel.class) : null);
    return userSession;
  }

  private void existing(UserSessionModel... userSessions) {
    when(sessions.getUserSessionsStream(any(), any(UserModel.class)))
        .thenAnswer(call -> Stream.of(userSessions));
  }

  @Test
  void succeedsWithoutChallengeWhenThereIsNoOtherSession() {
    existing();

    authenticator.authenticate(context);

    verify(context).success();
    verify(context, never()).challenge(any(Response.class));
  }

  @Test
  void ignoresSessionsOfOtherClients() {
    existing(sessionWithClient(false));

    authenticator.authenticate(context);

    verify(context).success();
  }

  @Test
  void doesNothingForAnUnprotectedClient() {
    when(client.getClientId()).thenReturn("citizen-app");
    existing(sessionWithClient(true));

    authenticator.authenticate(context);

    verify(context).success();
    verify(context, never()).challenge(any(Response.class));
  }

  @Test
  void doesNothingWithoutConfiguration() {
    when(context.getAuthenticatorConfig()).thenReturn(null);
    existing(sessionWithClient(true));

    authenticator.authenticate(context);

    verify(context).success();
  }

  @Test
  void asksForConfirmationWhenAnotherSessionExists() {
    existing(sessionWithClient(true));

    authenticator.authenticate(context);

    verify(form).createForm(SingleSessionAuthenticator.TEMPLATE);
    verify(context).challenge(any(Response.class));
    verify(context, never()).success();
  }

  @Test
  void cancelKeepsTheOtherSessionAndCancelsTheLogin() {
    existing(sessionWithClient(true));
    posted.putSingle(SingleSessionAuthenticator.FIELD_CANCEL, "true");

    try (MockedStatic<AuthenticationManager> manager =
        Mockito.mockStatic(AuthenticationManager.class)) {
      authenticator.action(context);

      manager.verifyNoInteractions();
    }
    verify(context).cancelLogin();
    verify(context, never()).success();
  }

  @Test
  void continueEndsOnlyThisClientsOtherSessionsAndRecordsTheReason() {
    var old = sessionWithClient(true);
    existing(old, sessionWithClient(false));

    try (MockedStatic<AuthenticationManager> manager =
        Mockito.mockStatic(AuthenticationManager.class)) {
      authenticator.action(context);

      manager.verify(
          () ->
              AuthenticationManager.backchannelLogoutUserSessionFromClient(
                  any(), any(), eq(old), eq(client), any(), any()));
      manager.verifyNoMoreInteractions();
    }
    verify(event).event(EventType.LOGOUT);
    verify(event)
        .detail(
            SingleSessionAuthenticator.REASON_DETAIL,
            SingleSessionAuthenticator.REASON_SESSION_REPLACED);
    verify(event).success();
    verify(context).success();
  }

  @Test
  void continueIsIdempotentWhenTheOtherSessionIsAlreadyGone() {
    existing();

    try (MockedStatic<AuthenticationManager> manager =
        Mockito.mockStatic(AuthenticationManager.class)) {
      authenticator.action(context);

      manager.verifyNoInteractions();
    }
    verify(context).success();
    assertThat(posted).isEmpty();
  }

  @Test
  void aFailureEndingOneSessionStillLetsTheLoginFinish() {
    existing(sessionWithClient(true));

    try (MockedStatic<AuthenticationManager> manager =
        Mockito.mockStatic(AuthenticationManager.class)) {
      manager
          .when(
              () ->
                  AuthenticationManager.backchannelLogoutUserSessionFromClient(
                      any(), any(), any(), any(), any(), any()))
          .thenThrow(new IllegalStateException("boom"));

      authenticator.action(context);
    }
    verify(context).success();
  }

  @Test
  void factoryDescribesAConfigurableRequiredStep() {
    var factory = new SingleSessionAuthenticatorFactory();

    assertThat(factory.getId()).isEqualTo("sumak-single-session");
    assertThat(factory.isConfigurable()).isTrue();
    assertThat(factory.getConfigProperties())
        .extracting(p -> p.getName())
        .containsExactly(SingleSessionAuthenticatorFactory.CONFIG_CLIENT_ID);
    assertThat(factory.create(null)).isInstanceOf(SingleSessionAuthenticator.class);
  }
}
