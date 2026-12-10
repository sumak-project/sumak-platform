package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.AuthenticationFailedException;
import ec.gob.sumak.identity.application.port.AuthenticationFailedException.Reason;
import ec.gob.sumak.identity.application.port.AuthenticationFailureLog;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.OidcIdentity;
import java.util.Objects;
import java.util.Optional;

/**
 * Maps an access token to an active internal account. It never creates accounts; authorization of
 * the requested action stays in each use case.
 */
public final class AuthenticateCallerService {
  private final IdentityProvider provider;
  private final IdentityAccountRepository accounts;
  private final IdentityTransaction transactions;
  private final AuthenticationFailureLog failures;
  private final FirstLoginActivation firstLogin;

  public AuthenticateCallerService(
      IdentityProvider provider,
      IdentityAccountRepository accounts,
      IdentityTransaction transactions,
      AuthenticationFailureLog failures) {
    this(provider, accounts, transactions, failures, (token, identity) -> Optional.empty());
  }

  public AuthenticateCallerService(
      IdentityProvider provider,
      IdentityAccountRepository accounts,
      IdentityTransaction transactions,
      AuthenticationFailureLog failures,
      FirstLoginActivation firstLogin) {
    this.firstLogin = Objects.requireNonNull(firstLogin, "firstLogin");
    this.provider = Objects.requireNonNull(provider, "provider");
    this.accounts = Objects.requireNonNull(accounts, "accounts");
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.failures = Objects.requireNonNull(failures, "failures");
  }

  public AuthenticatedCaller authenticate(String accessToken) {
    try {
      if (accessToken == null || accessToken.isBlank()) {
        throw new AuthenticationFailedException(Reason.MISSING_CREDENTIALS);
      }
      return map(accessToken, provider.authenticate(accessToken));
    } catch (AuthenticationFailedException rejected) {
      failures.record(rejected.reason());
      throw rejected;
    }
  }

  private AuthenticatedCaller map(String accessToken, OidcIdentity identity) {
    return transactions.required(
        () ->
            accounts
                .findByOidcIdentity(identity)
                .map(
                    account ->
                        account.status() == AccountStatus.ACTIVE
                            ? Optional.of(new AuthenticatedCaller(account.id(), account.channel()))
                            : Optional.<AuthenticatedCaller>empty())
                // An unknown subject may be a pre-registered staff member logging in first.
                .orElseGet(() -> firstLogin.activate(accessToken, identity))
                .orElseThrow(
                    () -> new AuthenticationFailedException(Reason.ACCOUNT_NOT_AUTHORIZED)));
  }
}
