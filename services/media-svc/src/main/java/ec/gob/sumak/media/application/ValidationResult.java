package ec.gob.sumak.media.application;

import ec.gob.sumak.media.domain.MediaStatus;
import java.util.UUID;

public record ValidationResult(UUID mediaId, MediaStatus status, long version) {}
