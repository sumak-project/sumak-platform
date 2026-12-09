package ec.gob.sumak.identity.infrastructure.directory;

import java.util.Optional;
import java.util.Set;

/**
 * Read-only directory query used by {@link LdapStaffDirectory}; the JNDI details stay behind it.
 */
public interface LdapLookup {
  /** The entry with the immutable directory id, or empty; throws when the directory fails. */
  Optional<Entry> findByUuid(String uuid);

  /**
   * @param ref opaque directory reference (the entry id, never a name or cedula)
   * @param disabled the account is disabled in the directory
   * @param groups common names of the groups the entry belongs to
   */
  record Entry(String ref, boolean disabled, Set<String> groups) {
    public Entry {
      groups = Set.copyOf(groups);
    }
  }
}
