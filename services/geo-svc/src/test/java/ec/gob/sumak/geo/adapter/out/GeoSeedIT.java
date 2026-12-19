package ec.gob.sumak.geo.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class GeoSeedIT {
  @Test
  void syntheticTerritoryIsLoadedOnlyOnRequestAndCanBeReapplied() throws SQLException {
    try (var postgres = GeoDatabase.start("classpath:db/migration")) {
      var jdbc =
          new JdbcTemplate(
              new DriverManagerDataSource(
                  GeoDatabase.url(postgres),
                  GeoDatabase.RUNTIME_USER,
                  GeoDatabase.RUNTIME_PASSWORD));
      String count = "SELECT count(*) FROM territorial_unit";
      assertThat(jdbc.queryForObject(count, Integer.class)).isZero();

      GeoDatabase.migrate(postgres, "classpath:db/migration", "classpath:db/seed");
      assertThat(jdbc.queryForObject(count, Integer.class)).isEqualTo(6);

      // Forget the run so Flyway executes the repeatable script again over the same rows.
      try (var connection = GeoDatabase.admin(postgres);
          var statement = connection.createStatement()) {
        statement.execute("DELETE FROM flyway_schema_history WHERE version IS NULL");
      }
      var again = GeoDatabase.migrate(postgres, "classpath:db/migration", "classpath:db/seed");
      assertThat(again.migrationsExecuted).isEqualTo(1);
      assertThat(jdbc.queryForObject(count, Integer.class)).isEqualTo(6);
    }
  }
}
