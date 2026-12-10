package ec.gob.sumak.config.application.port;

import ec.gob.sumak.config.domain.ConfigurationParameter;
import java.util.Optional;

public interface ConfigurationParameterRepository {
  /** Adds a parameter; raises {@link DuplicateParameterKeyException} if the key exists. */
  void register(ConfigurationParameter parameter);

  Optional<ConfigurationParameter> findByKey(String key);
}
