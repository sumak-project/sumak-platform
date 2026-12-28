package ec.gob.sumak.media.application.port;

import ec.gob.sumak.media.domain.MediaStatus;
import ec.gob.sumak.media.domain.ResourceKind;
import java.time.Instant;
import java.util.UUID;

/**
 * A fact of a media object. {@code reasonCode} is set only for {@link Type#MEDIA_REJECTED}. No URL,
 * key or personal data.
 */
public record MediaEvent(
    UUID eventId,
    Instant occurredAt,
    Type type,
    UUID mediaRef,
    long aggregateVersion,
    ResourceKind resourceKind,
    MediaStatus status,
    String reasonCode) {

  /** The event type names, with their wire name. */
  public enum Type {
    MEDIA_UPLOAD_CONFIRMED("MediaUploadConfirmed"),
    MEDIA_REJECTED("MediaRejected");

    private final String wireName;

    Type(String wireName) {
      this.wireName = wireName;
    }

    public String wireName() {
      return wireName;
    }
  }
}
