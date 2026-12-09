package ec.gob.sumak.keycloak.session;

import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import org.jboss.logging.Logger;
import org.keycloak.authentication.AuthenticationFlowContext;
import org.keycloak.authentication.Authenticator;
import org.keycloak.events.EventType;
import org.keycloak.models.ClientModel;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.models.UserSessionModel;
import org.keycloak.services.managers.AuthenticationManager;

/**
 * Limits the configured client to one session per user (SCRUM-261). When the user already has
 * another session for that client, a confirmation page is shown. "Continuar" ends the other
 * sessions of that client only and finishes the login; "Cancelar" cancels this login and keeps
 * them. Without another session, or for any other client, it succeeds at once, so repeating the
 * step is harmless. Each ended session records a {@code LOGOUT} event with the detail {@code
 * reason=session_replaced} (the Keycloak event types cannot be extended); notification-svc turns it
 * into a notice. Logs carry no user name, id, address or token.
 */
final class SingleSessionAuthenticator implements Authenticator {
  static final String TEMPLATE = "sumak-session-confirm.ftl";
  static final String FIELD_CANCEL = "cancel";
  static final String REASON_DETAIL = "reason";
  static final String REASON_SESSION_REPLACED = "session_replaced";

  private static final Logger LOG = Logger.getLogger(SingleSessionAuthenticator.class);

  @Override
  public void authenticate(AuthenticationFlowContext context) {
    ClientModel client = protectedClient(context);
    if (client == null) {
      context.success();
      return;
    }
    int others = otherSessions(context, client).size();
    if (others == 0) {
      LOG.debugf("single_session: no other session, sign-in continues");
      context.success();
      return;
    }
    LOG.infof("single_session: confirmation required, other_sessions=%d", others);
    Response page = context.form().setAttribute("otherSessions", others).createForm(TEMPLATE);
    context.challenge(page);
  }

  @Override
  public void action(AuthenticationFlowContext context) {
    MultivaluedMap<String, String> form = context.getHttpRequest().getDecodedFormParameters();
    if (form != null && form.containsKey(FIELD_CANCEL)) {
      LOG.infof("single_session: user kept the other session, sign-in cancelled");
      context.cancelLogin();
      return;
    }
    ClientModel client = protectedClient(context);
    if (client == null) {
      context.success();
      return;
    }
    List<UserSessionModel> others = otherSessions(context, client);
    int ended = 0;
    for (UserSessionModel old : others) {
      if (end(context, client, old)) {
        ended++;
      }
    }
    LOG.infof("single_session: sessions ended=%d of %d", ended, others.size());
    context.success();
  }

  /** Ends the client's part of one session and records the replacement event. */
  private static boolean end(
      AuthenticationFlowContext context, ClientModel client, UserSessionModel old) {
    KeycloakSession session = context.getSession();
    RealmModel realm = context.getRealm();
    try {
      context
          .getEvent()
          .clone()
          .event(EventType.LOGOUT)
          .client(client)
          .user(old.getUser())
          .session(old)
          .detail(REASON_DETAIL, REASON_SESSION_REPLACED)
          .success();
      AuthenticationManager.backchannelLogoutUserSessionFromClient(
          session,
          realm,
          old,
          client,
          context.getUriInfo(),
          context.getHttpRequest().getHttpHeaders());
      return true;
    } catch (RuntimeException failure) {
      LOG.warnf("single_session: could not end a session: %s", failure.getClass().getSimpleName());
      return false;
    }
  }

  private static ClientModel protectedClient(AuthenticationFlowContext context) {
    var config = context.getAuthenticatorConfig();
    Map<String, String> values = config == null ? null : config.getConfig();
    String id =
        values == null ? null : values.get(SingleSessionAuthenticatorFactory.CONFIG_CLIENT_ID);
    if (id == null || id.isBlank()) {
      LOG.warnf("single_session: no client configured, the step does nothing");
      return null;
    }
    ClientModel current = context.getAuthenticationSession().getClient();
    if (current == null || !id.trim().equals(current.getClientId())) {
      LOG.debugf("single_session: client is not protected, sign-in continues");
      return null;
    }
    return current;
  }

  private static List<UserSessionModel> otherSessions(
      AuthenticationFlowContext context, ClientModel client) {
    UserModel user = context.getUser();
    KeycloakSession session = context.getSession();
    return session
        .sessions()
        .getUserSessionsStream(context.getRealm(), user)
        .filter(us -> us.getAuthenticatedClientSessionByClient(client.getId()) != null)
        .toList();
  }

  @Override
  public boolean requiresUser() {
    return true;
  }

  @Override
  public boolean configuredFor(KeycloakSession session, RealmModel realm, UserModel user) {
    return true;
  }

  @Override
  public void setRequiredActions(KeycloakSession session, RealmModel realm, UserModel user) {
    // No required action.
  }

  @Override
  public void close() {
    // Stateless.
  }
}
