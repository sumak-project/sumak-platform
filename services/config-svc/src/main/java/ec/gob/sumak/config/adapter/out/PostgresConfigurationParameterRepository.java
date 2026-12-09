package ec.gob.sumak.config.adapter.out;

import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.DuplicateParameterKeyException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class PostgresConfigurationParameterRepository
    implements ConfigurationParameterRepository {
  private static final Logger LOG =
      LoggerFactory.getLogger(PostgresConfigurationParameterRepository.class);
  private static final String INSERT =
      """
      INSERT INTO configuration_parameter (id, key, description, value_type, enabled)
      VALUES (?, ?, ?, ?, ?)
      ON CONFLICT (key) DO NOTHING
      """;
  private static final String SELECT =
      """
      SELECT id, key, description, value_type, enabled
      FROM configuration_parameter
      WHERE key = ?
      """;

  private final DataSource dataSource;

  public PostgresConfigurationParameterRepository(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
  }

  @Override
  public void register(ConfigurationParameter parameter) {
    Objects.requireNonNull(parameter, "parameter");
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(INSERT)) {
      statement.setObject(1, parameter.parameterId());
      statement.setString(2, parameter.key());
      statement.setString(3, parameter.description());
      statement.setString(4, parameter.valueType().name());
      statement.setBoolean(5, parameter.enabled());
      if (statement.executeUpdate() != 1) {
        LOG.atDebug()
            .addKeyValue("operation", "store_register_parameter")
            .log("parameter {} is already registered", parameter.key());
        throw new DuplicateParameterKeyException(parameter.key());
      }
      LOG.atInfo()
          .addKeyValue("operation", "store_register_parameter")
          .log("parameter {} registered", parameter.key());
    } catch (SQLException failure) {
      logStoreFailure("store_register_parameter", failure);
      throw new IllegalStateException("failed to register configuration parameter", failure);
    }
  }

  @Override
  public Optional<ConfigurationParameter> findByKey(String key) {
    try (var connection = dataSource.getConnection();
        var statement = connection.prepareStatement(SELECT)) {
      statement.setString(1, Objects.requireNonNull(key, "key"));
      try (var result = statement.executeQuery()) {
        if (!result.next()) {
          return Optional.empty();
        }
        return Optional.of(
            new ConfigurationParameter(
                result.getObject("id", UUID.class),
                result.getString("key"),
                result.getString("description"),
                ParameterValueType.valueOf(result.getString("value_type")),
                result.getBoolean("enabled")));
      }
    } catch (SQLException failure) {
      logStoreFailure("store_read_parameter", failure);
      throw new IllegalStateException("failed to read configuration parameter", failure);
    }
  }

  private static void logStoreFailure(String operation, SQLException failure) {
    LOG.atError()
        .addKeyValue("operation", operation)
        .addKeyValue("error_code", "STORE_UNAVAILABLE")
        .log("parameter store failed: SQLState {}", failure.getSQLState());
  }
}
