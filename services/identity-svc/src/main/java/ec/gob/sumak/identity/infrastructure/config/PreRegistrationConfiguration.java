package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.ActivateStaffAtFirstLoginService;
import ec.gob.sumak.identity.application.ImportPreRegisteredStaffService;
import ec.gob.sumak.identity.application.StaffReference;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentityProvider;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.StaffLoginClaims;
import ec.gob.sumak.identity.application.port.StaffRegistry;
import ec.gob.sumak.identity.infrastructure.persistence.JdbcGadStaffRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Enables the staff pre-registration import when {@code sumak.identity.gad.url} is set. The import
 * runs at startup only when {@code sumak.identity.gad.import-on-start} is true; it is idempotent.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "sumak.identity.gad.url")
class PreRegistrationConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(PreRegistrationConfiguration.class);

  @Bean
  StaffRegistry staffRegistry(
      @Value("${sumak.identity.gad.url}") String url,
      @Value("${sumak.identity.gad.username}") String username,
      @Value("${sumak.identity.gad.password}") String password) {
    return new JdbcGadStaffRegistry(url, username, password);
  }

  @Bean
  ImportPreRegisteredStaffService importPreRegisteredStaffService(
      StaffRegistry registry,
      @Value("${sumak.identity.gad.reference-key}") String referenceKey,
      IdentityAccountRepository accounts,
      IdentityPersonLinkRepository personLinks,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    return new ImportPreRegisteredStaffService(
        registry,
        new StaffReference(referenceKey.getBytes(StandardCharsets.UTF_8)),
        accounts,
        personLinks,
        securityEvents,
        transactions,
        clock,
        telemetry);
  }

  @Bean
  ActivateStaffAtFirstLoginService activateStaffAtFirstLoginService(
      IdentityProvider provider,
      @Value("${sumak.identity.gad.reference-key}") String referenceKey,
      IdentityAccountRepository accounts,
      IdentityPersonLinkRepository personLinks,
      IdentitySecurityEventLog securityEvents,
      IdentityTransaction transactions,
      Clock clock,
      IdentityOperationTelemetry telemetry) {
    StaffLoginClaims claims =
        provider instanceof StaffLoginClaims supported ? supported : token -> Optional.empty();
    return new ActivateStaffAtFirstLoginService(
        claims,
        new StaffReference(referenceKey.getBytes(StandardCharsets.UTF_8)),
        accounts,
        personLinks,
        securityEvents,
        transactions,
        clock,
        telemetry);
  }

  @Bean
  @ConditionalOnProperty(name = "sumak.identity.gad.import-on-start", havingValue = "true")
  ApplicationRunner preRegistrationImportRunner(ImportPreRegisteredStaffService service) {
    return arguments -> {
      try {
        var summary = service.importAll();
        LOG.info(
            "pre-registration import finished read={} created={} skipped={}",
            summary.read(),
            summary.created(),
            summary.skipped());
      } catch (RuntimeException failure) {
        // A registry outage must not stop the service from serving logins.
        LOG.error("pre-registration import failed error_code=IMPORT_FAILED", failure);
      }
    };
  }
}
