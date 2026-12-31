package ec.gob.sumak.engagement.application.port;

import ec.gob.sumak.engagement.domain.Meeting;
import java.util.Optional;
import java.util.UUID;

/** Persistence of the meeting aggregate and its acta (owner: engagement-svc only). */
public interface MeetingRepository {
  Optional<Meeting> findById(UUID id);

  /** Stores a new meeting; a duplicate id is a store failure. */
  void add(Meeting meeting);

  /**
   * Stores the changed meeting with its complete acta, only if its stored row version is still
   * {@code expectedRowVersion}. Never touches the attendance count. Returns false when it changed
   * meanwhile.
   */
  boolean update(Meeting meeting, long expectedRowVersion);
}
