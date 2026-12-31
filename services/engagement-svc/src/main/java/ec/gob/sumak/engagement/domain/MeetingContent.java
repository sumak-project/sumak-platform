package ec.gob.sumak.engagement.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Everything an administrator writes to announce a meeting. The citizen app composes the "when"
 * line from {@code scheduledAt} and {@code location}. Validated on construction.
 */
public record MeetingContent(
    LocalizedText tag,
    LocalizedText title,
    LocalizedText location,
    Instant scheduledAt,
    boolean urgent) {
  public MeetingContent {
    Objects.requireNonNull(tag, "tag").bounded("tag", 60);
    Objects.requireNonNull(title, "title").bounded("title", 220);
    Objects.requireNonNull(location, "location").bounded("location", 200);
    Objects.requireNonNull(scheduledAt, "scheduledAt");
  }
}
