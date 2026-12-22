package ec.gob.sumak.works.application.port;

import ec.gob.sumak.works.domain.Work;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PublishedWorks {
  /** The last item of the previous page. */
  record Position(Instant publishedAt, UUID workRef) {}

  /**
   * Published works, newest first, strictly after {@code after}. {@code parishRef} and {@code
   * after} may be null.
   */
  List<Work> published(UUID parishRef, Position after, int limit);
}
