package ec.gob.sumak.geo.adapter.out;

import ec.gob.sumak.geo.application.GeoStoreException;
import ec.gob.sumak.geo.application.port.TerritoryReader;
import ec.gob.sumak.geo.domain.GeoPoint;
import ec.gob.sumak.geo.domain.Parish;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** PostGIS reads. A failure is logged by class name only: messages may echo the point. */
final class PostgresTerritoryReader implements TerritoryReader {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresTerritoryReader.class);
  private static final String PUBLISHED_PARISHES =
      """
      SELECT u.id, u.code, u.name, v.version
      FROM territorial_unit u
      JOIN territory_polygon_version v ON v.unit_id = u.id
      WHERE u.kind = 'PARISH' AND u.active AND v.status = 'PUBLISHED'
        AND v.effective_from <= CURRENT_DATE
        AND (v.effective_until IS NULL OR v.effective_until >= CURRENT_DATE)
      """;
  // On a shared edge both parishes cover the point; the lowest code wins deterministically.
  private static final String COVERING =
      PUBLISHED_PARISHES
          + " AND ST_Covers(v.geom, ST_SetSRID(ST_MakePoint(?, ?), 4326)) ORDER BY u.code LIMIT 1";
  private static final String ALL = PUBLISHED_PARISHES + " ORDER BY u.code";
  private static final RowMapper<Parish> PARISH =
      (rs, row) ->
          new Parish(
              rs.getObject("id", UUID.class),
              rs.getString("code"),
              rs.getString("name"),
              rs.getLong("version"));

  private final JdbcTemplate jdbc;

  PostgresTerritoryReader(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Parish> parishCovering(GeoPoint point) {
    try {
      return jdbc.query(COVERING, PARISH, point.longitude(), point.latitude()).stream().findFirst();
    } catch (DataAccessException failure) {
      throw unavailable("find_parish", failure);
    }
  }

  @Override
  public List<Parish> activeParishes() {
    try {
      return jdbc.query(ALL, PARISH);
    } catch (DataAccessException failure) {
      throw unavailable("list_parishes", failure);
    }
  }

  private GeoStoreException unavailable(String operation, DataAccessException failure) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("territory store failed: {}", failure.getClass().getSimpleName());
    // The cause is dropped on purpose: its message can contain the query parameters.
    return new GeoStoreException("territory store failed", null);
  }
}
