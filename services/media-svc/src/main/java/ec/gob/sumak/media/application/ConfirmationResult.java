package ec.gob.sumak.media.application;

import ec.gob.sumak.media.domain.MediaStatus;
import java.util.UUID;

/** {@code reasonCode} is null unless the media was rejected. */
public record ConfirmationResult(
    UUID mediaId, MediaStatus status, String reasonCode, long version) {}
