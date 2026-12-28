package ec.gob.sumak.media.domain;

import java.util.UUID;

/**
 * What may leave the service about a ready media object. By design it has no capture date and no
 * coordinates; a test guards the component list.
 */
public record PublicMediaCopy(
    UUID mediaRef,
    ResourceKind resourceKind,
    String contentType,
    long sizeBytes,
    String sha256,
    Classification classification,
    long version) {}
