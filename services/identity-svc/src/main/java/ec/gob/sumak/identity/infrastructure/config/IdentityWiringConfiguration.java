package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.AssignInstitutionalRolesService;
import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.ListInstitutionalUsersService;
import ec.gob.sumak.identity.application.MyAdminIdentityService;
import ec.gob.sumak.identity.application.SetInstitutionalUserStatusService;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.InstitutionalUserDirectory;
import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.infrastructure.directory.UnavailableStaffDirectory;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcCommandReceiptRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityAccountRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityEventOutbox;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityPersonLinkRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentitySecurityEventLog;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityTransaction;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcInstitutionalUserDirectory;
import java.time.Clock;
import javax.sql.DataSource;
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
  JdbcIdentityTransaction identityTransaction(DataSource dataSource) {
    return new JdbcIdentityTransaction(dataSource);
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
  IdentityEventOutbox identityEventOutbox(JdbcIdentityTransaction transactions) {
    return new JdbcIdentityEventOutbox(transactions);
  }

  @Bean
  IdentityPersonLinkRepository identityPersonLinkRepository(JdbcIdentityTransaction transactions) {
    return new JdbcIdentityPersonLinkRepository(transactions);
  }

  @Bean
  StaffDirectory staffDirectory() {
    return new UnavailableStaffDirectory();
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
      Clock clock) {
    return new LinkInstitutionalUserService(
        accounts, personLinks, directory, receipts, outbox, securityEvents, transactions, clock);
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
      Clock clock) {
    return new SetInstitutionalUserStatusService(
        accounts, receipts, outbox, securityEvents, transactions, clock);
  }

  @Bean
  AssignInstitutionalRolesService assignInstitutionalRolesService(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock) {
    return new AssignInstitutionalRolesService(
        accounts, receipts, outbox, securityEvents, transactions, clock);
  }

  @Bean
  MyAdminIdentityService myAdminIdentityService(
      IdentityAccountRepository accounts, IdentityTransaction transactions, Clock clock) {
    return new MyAdminIdentityService(accounts, transactions, clock);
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
      Clock clock) {
    return new ListInstitutionalUsersService(accounts, directory, transactions, clock);
  }
}
