package ec.gob.sumak.identity.infrastructure.directory;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Versioned mapping of approved directory groups to institutional roles. A group that is not in the
 * file grants nothing.
 */
public final class ApprovedGroupRoles {
  private static final Logger LOG = LoggerFactory.getLogger(ApprovedGroupRoles.class);

  private final Map<String, InstitutionalRole> byGroup;

  public ApprovedGroupRoles(Map<String, InstitutionalRole> byGroup) {
    Map<String, InstitutionalRole> normalized = new HashMap<>();
    byGroup.forEach((group, role) -> normalized.put(normalize(group), role));
    this.byGroup = Map.copyOf(normalized);
  }

  /** Reads {@code <group common name>=<InstitutionalRole name>} lines; a bad line fails startup. */
  public static ApprovedGroupRoles load(InputStream source) {
    Properties properties = new Properties();
    try {
      properties.load(source);
    } catch (IOException e) {
      LOG.error("approved groups file could not be read", e);
      throw new UncheckedIOException(e);
    }
    Map<String, InstitutionalRole> mapping = new HashMap<>();
    for (String group : properties.stringPropertyNames()) {
      mapping.put(group, InstitutionalRole.valueOf(properties.getProperty(group).trim()));
    }
    LOG.info("approved groups loaded count={}", mapping.size());
    return new ApprovedGroupRoles(mapping);
  }

  /** Roles granted by the given group names; unknown groups are ignored with a warning. */
  public Set<InstitutionalRole> rolesFor(Set<String> groups) {
    return groups.stream()
        .map(
            group -> {
              InstitutionalRole role = byGroup.get(normalize(group));
              if (role == null) {
                LOG.warn("directory group is not approved and grants nothing");
              }
              return role;
            })
        .filter(role -> role != null)
        .collect(Collectors.toUnmodifiableSet());
  }

  private static String normalize(String group) {
    return group.trim().toLowerCase(Locale.ROOT);
  }
}
