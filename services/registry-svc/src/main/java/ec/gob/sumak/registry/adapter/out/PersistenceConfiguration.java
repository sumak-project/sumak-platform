package ec.gob.sumak.registry.adapter.out;

import ec.gob.sumak.registry.application.CheckEligibilityService;
import ec.gob.sumak.registry.application.RequestRegistryImportService;
import ec.gob.sumak.registry.application.port.HmacKeyProvider;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Wires the command side. The one-off migration never builds it. */
@Configuration(proxyBeanMethods = false)
@Profile("!migration")
class PersistenceConfiguration {

  /** Refuse-all default while no pepper secret id is injected (see KeyCustodyConfiguration). */
  @Bean
  @ConditionalOnExpression("'${sumak.registry.key-custody.secret-id:}'.trim() == ''")
  HmacKeyProvider hmacKeyProvider() {
    return new UnavailableHmacKeyProvider();
  }

  @Bean
  CheckEligibilityService checkEligibilityService(
      JdbcTemplate jdbc,
      HmacKeyProvider keys,
      @Value("${sumak.registry.eligibility.validity:PT5M}") Duration validity,
      PlatformTransactionManager transactionManager) {
    return new CheckEligibilityService(
        new PostgresRegistryRecords(jdbc),
        new PostgresValidations(jdbc),
        new PostgresIdempotencyStore(jdbc),
        keys,
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC(),
        validity);
  }

  @Bean
  RequestRegistryImportService requestRegistryImportService(
      JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
    return new RequestRegistryImportService(
        new PostgresBatchRepository(jdbc),
        new PostgresIdempotencyStore(jdbc),
        new TransactionalUnitOfWork(new TransactionTemplate(transactionManager)),
        Clock.systemUTC());
  }
}
