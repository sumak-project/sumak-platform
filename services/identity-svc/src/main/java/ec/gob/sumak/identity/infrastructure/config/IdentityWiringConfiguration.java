package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.LinkInstitutionalUserService;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcCommandReceiptRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityAccountRepository;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityEventOutbox;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcIdentityTransaction;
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
  LinkInstitutionalUserService linkInstitutionalUserService(
      IdentityAccountRepository accounts,
      CommandReceiptRepository receipts,
      IdentityEventOutbox outbox,
      IdentityTransaction transactions,
      Clock clock) {
    return new LinkInstitutionalUserService(accounts, receipts, outbox, transactions, clock);
  }
}
