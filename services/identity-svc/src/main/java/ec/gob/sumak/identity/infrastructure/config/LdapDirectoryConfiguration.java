package ec.gob.sumak.identity.infrastructure.config;

import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.infrastructure.directory.ApprovedGroupRoles;
import ec.gob.sumak.identity.infrastructure.directory.JndiLdapLookup;
import ec.gob.sumak.identity.infrastructure.directory.LdapDirectorySettings;
import ec.gob.sumak.identity.infrastructure.directory.LdapStaffDirectory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Enables the read-only LDAP staff directory when {@code sumak.identity.directory.ldap.url} is set.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "sumak.identity.directory.ldap.url")
class LdapDirectoryConfiguration {
  private static final Logger LOG = LoggerFactory.getLogger(LdapDirectoryConfiguration.class);

  @Bean
  LdapDirectorySettings ldapDirectorySettings(
      @Value("${sumak.identity.directory.ldap.url}") String url,
      @Value("${sumak.identity.directory.ldap.allow-plain:false}") boolean allowPlain,
      @Value("${sumak.identity.directory.ldap.bind-dn}") String bindDn,
      @Value("${sumak.identity.directory.ldap.bind-password}") String bindPassword,
      @Value("${sumak.identity.directory.ldap.user-base-dn}") String userBaseDn,
      @Value("${sumak.identity.directory.ldap.group-base-dn}") String groupBaseDn,
      @Value("${sumak.identity.directory.ldap.uuid-attribute:entryUUID}") String uuidAttribute,
      @Value("${sumak.identity.directory.ldap.disabled-attribute:employeeType}")
          String disabledAttribute,
      @Value("${sumak.identity.directory.ldap.disabled-value:disabled}") String disabledValue,
      @Value("${sumak.identity.directory.ldap.timeout:PT3S}") Duration timeout) {
    LOG.info("ldap staff directory enabled allow_plain={}", allowPlain);
    return new LdapDirectorySettings(
        URI.create(url),
        allowPlain,
        bindDn,
        bindPassword,
        userBaseDn,
        groupBaseDn,
        uuidAttribute,
        disabledAttribute,
        disabledValue,
        timeout);
  }

  @Bean
  ApprovedGroupRoles approvedGroupRoles(
      @Value("${sumak.identity.directory.ldap.approved-groups-file}") Path file) {
    try (InputStream in = Files.newInputStream(file)) {
      return ApprovedGroupRoles.load(in);
    } catch (IOException e) {
      LOG.error("approved groups file is unreadable", e);
      throw new UncheckedIOException(e);
    }
  }

  @Bean
  StaffDirectory ldapStaffDirectory(
      LdapDirectorySettings settings, ApprovedGroupRoles groups, Clock clock) {
    return new LdapStaffDirectory(new JndiLdapLookup(settings), groups, clock);
  }
}
