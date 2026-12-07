package ec.gob.sumak.identity.application.port;

import java.util.List;

/**
 * Read-only view of the institutional staff registry (the GAD staff database, which identity does
 * not own). Only the national identifiers are read: names stay in the registry.
 */
public interface StaffRegistry {
  /** National identifiers of every staff member; callers must never log or persist them. */
  List<String> nationalIds();
}
