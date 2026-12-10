package ec.gob.sumak.identity.infrastructure.directory;

import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Proves a staff subject against the institutional directory without creating anything
 * (RF-AUTH-18). It fails closed: a directory error, a disabled account or a subject without an
 * approved group yields no proof.
 */
public final class LdapStaffDirectory implements StaffDirectory {
  private static final Logger LOG = LoggerFactory.getLogger(LdapStaffDirectory.class);
  static final String METHOD = "ldap";

  private final LdapLookup lookup;
  private final ApprovedGroupRoles approvedGroups;
  private final Clock clock;

  public LdapStaffDirectory(LdapLookup lookup, ApprovedGroupRoles approvedGroups, Clock clock) {
    this.lookup = Objects.requireNonNull(lookup, "lookup");
    this.approvedGroups = Objects.requireNonNull(approvedGroups, "approvedGroups");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public Optional<StaffSubjectProof> verify(OidcIdentity identity) {
    String uuid = directoryId(identity.subject());
    if (uuid == null) {
      LOG.warn("staff subject is not federated from the directory");
      return Optional.empty();
    }
    LdapLookup.Entry entry;
    try {
      entry = lookup.findByUuid(uuid).orElse(null);
    } catch (RuntimeException e) {
      LOG.error("directory lookup failed; failing closed error_code=DIRECTORY_UNAVAILABLE", e);
      return Optional.empty();
    }
    if (entry == null) {
      LOG.warn("staff subject not found in the directory");
      return Optional.empty();
    }
    if (entry.disabled()) {
      LOG.warn("staff subject is disabled in the directory");
      return Optional.empty();
    }
    if (approvedGroups.rolesFor(entry.groups()).isEmpty()) {
      LOG.warn("staff subject has no approved group");
      return Optional.empty();
    }
    LOG.debug("staff subject proven by the directory");
    return Optional.of(
        new StaffSubjectProof(entry.ref(), "ldap:" + entry.ref(), METHOD, clock.instant()));
  }

  /** Keycloak federated subjects look like {@code f:<component id>:<directory id>}. */
  static String directoryId(String subject) {
    if (!subject.startsWith("f:")) {
      return null;
    }
    int last = subject.lastIndexOf(':');
    String id = subject.substring(last + 1);
    return last > 1 && !id.isBlank() ? id : null;
  }
}
