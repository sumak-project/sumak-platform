package ec.gob.sumak.geo.application.port;

import ec.gob.sumak.geo.domain.GeoPoint;
import ec.gob.sumak.geo.domain.Parish;
import java.util.List;
import java.util.Optional;

public interface TerritoryReader {
  /** The published parish whose polygon covers the point (boundary included). */
  Optional<Parish> parishCovering(GeoPoint point);

  List<Parish> activeParishes();
}
