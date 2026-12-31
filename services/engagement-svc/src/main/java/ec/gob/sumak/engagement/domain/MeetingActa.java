package ec.gob.sumak.engagement.domain;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The minutes of a meeting: ordered text blocks and/or one file kept by media-svc (only its
 * reference is stored). At least one of the two must exist.
 */
public record MeetingActa(List<ActaBlock> blocks, UUID mediaFile) {
  public static final int MAX_BLOCKS = 60;

  public MeetingActa {
    Objects.requireNonNull(blocks, "blocks");
    if (blocks.size() > MAX_BLOCKS) {
      throw new InvalidContentException("more than " + MAX_BLOCKS + " blocks");
    }
    if (blocks.isEmpty() && mediaFile == null) {
      throw new InvalidContentException("an acta needs a text block or a file");
    }
    blocks = List.copyOf(blocks);
  }

  public Optional<UUID> mediaFileId() {
    return Optional.ofNullable(mediaFile);
  }
}
