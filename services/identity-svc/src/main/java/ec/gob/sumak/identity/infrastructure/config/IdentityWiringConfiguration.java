package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.ListInstitutionalUsersService;
import ec.gob.sumak.identity.application.MyAdminIdentityService;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentityProviderSessions;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.InstitutionalUserDirectory;
import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.infrastructure.directory.ApprovedGroupRoles;
import ec.gob.sumak.identity.infrastructure.directory.JndiLdapLookup;
import ec.gob.sumak.identity.infrastructure.directory.LdapDirectorySettings;
import ec.gob.sumak.identity.infrastructure.directory.LdapStaffDirectory;
import ec.gob.sumak.identity.infrastructure.directory.UnavailableStaffDirectory;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcCommandReceiptRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityAccountRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityEventOutbox;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityPersonLinkRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentitySecurityEventLog;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityTransaction;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcInstitutionalUserDirectory;
import ec.gob.sumak.identity.infrastructure.telemetry.AuthenticationFailureTelemetry;
import ec.gob.sumak.identity.infrastructure.telemetry.ObservedIdentityOperationTelemetry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Composition root: binds the application ports to their PostgreSQL adapters. */
@Configuration(proxyBeanMethods = false)
class IdentityWiringConfiguration {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  IdentityOperationTelemetry identityOperationTelemetry(ObservationRegistry observations) {
    return new ObservedIdentityOperationTelemetry(observations);
  }

  @Bean
  AuthenticationFailureTelemetry authenticationFailureTelemetry(MeterRegistry meters) {
    return new AuthenticationFailureTelemetry(meters);
  }

  @Bean
  JdbcIdentityTransaction identityTransaction(DataSource dataSource, OpenTelemetry telemetry) {
    return new JdbcIdentityTransaction(dataSource, telemetry);
  }

  @Bean
  IdentityAccountRepository identityAccountRepository(JdbcIdentityTransaction transactions) {
    return new JdbcIdentityAccountRepository(transactions);
  }

  @Bean
  CommandReceiptRepository commandReceiptRepository(JdbcIdentityTransaction transactions) {
    return new JdbcCommandReceiptRepository(transactions);
  }

  @Bean
  IdentityEventOutbox identityEventOutbox(
      JdbcIdentityTransaction transactions,
      @org.springframework.beans.factory.annotation.Value("${sumak.telemetry.environment:dev}")
          String environment) {
    return new JdbcIdentityEventOutbox(transactions, EventEnvironment.resolve(environment));
  }

  @Bean
  IdentityPersonLinkRepository identityPersonLinkRepository(JdbcIdentityTransaction transactions) {
    return new JdbcIdentityPersonLinkRepository(transactions);
  }

  /**
   * The read-only LDAP directory when {@link LdapDirectoryConfiguration} is active, otherwise the
   * fail-closed default.
   */
  @Bean
  StaffDirectory staffDirectory(
      ObjectProvider<LdapDirectorySettings> ldapSettings,
      ObjectProvider<ApprovedGroupRoles> approvedGroups,
      Clock clock) {
    LdapDirectorySettings settings = ldapSettings.getIfAvailable();
    if (settings == null) {
      return new UnavailableStaffDirectory();
    }
    return new LdapStaffDirectory(new JndiLdapLookup(settings), approvedGroups.getObject(), clock);
  }

  @Bean
  LinkInstitutionalUserService linkInstitutionalUserService(
      IdentityAccountRepository accounts,
      IdentityPersonLinkRepository personLinks,
      StaffDirectory directory,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    return new LinkInstitutionalUserService(
        accounts,
        personLinks,
        directory,
        receipts,
        outbox,
        securityEvents,
        transactions,
        clock,
        telemetry);
  }

  @Bean
  IdentitySecurityEventLog identitySecurityEventLog(JdbcIdentityTransaction transactions) {
    return new JdbcIdentitySecurityEventLog(transactions);
  }

  @Bean
  SetInstitutionalUserStatusService setInstitutionalUserStatusService(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry,
      IdentityProviderSessions sessions) {
    return new SetInstitutionalUserStatusService(
        accounts, receipts, outbox, securityEvents, transactions, clock, telemetry, sessions);
  }

  @Bean
  AssignInstitutionalRolesService assignInstitutionalRolesService(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry,
      IdentityProviderSessions sessions) {
    return new AssignInstitutionalRolesService(
        accounts, receipts, outbox, securityEvents, transactions, clock, telemetry, sessions);
  }

  @Bean
  MyAdminIdentityService myAdminIdentityService(
      IdentityAccountRepository accounts,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    return new MyAdminIdentityService(accounts, transactions, clock, telemetry);
  }

  @Bean
  InstitutionalUserDirectory institutionalUserDirectory(
      JdbcIdentityTransaction transactions, IdentityAccountRepository accounts) {
    return new JdbcInstitutionalUserDirectory(transactions, accounts);
  }

  @Bean
  ListInstitutionalUsersService listInstitutionalUsersService(
      IdentityAccountRepository accounts,
      InstitutionalUserDirectory directory,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    return new ListInstitutionalUsersService(accounts, directory, transactions, clock, telemetry);
  }
}
