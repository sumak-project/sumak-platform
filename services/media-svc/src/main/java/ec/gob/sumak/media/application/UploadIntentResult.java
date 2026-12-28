package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.StorageGateway.UploadTarget;
import java.time.Instant;
import java.util.UUID;

public record UploadIntentResult(
    UUID mediaId, UUID intentId, UploadTarget target, Instant expiresAt) {}
