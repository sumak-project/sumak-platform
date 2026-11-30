package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.config.ConfigBackend;
import ec.gob.sumak.bffadmin.graphql.ConfigRequests.UpdateAgeThresholdsInput;
import java.time.Instant;
import java.util.List;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * The four configuration operations. A rejected caller fails before its arguments are mapped and
 * never reaches the backend.
 */
@Controller
class ConfigController {
  private final ConfigBackend backend;

  ConfigController(ConfigBackend backend) {
    this.backend = backend;
  }

  @QueryMapping
  Mono<List<ConfigViews.ParameterVersion>> configuration(
      @Argument List<String> keys,
      @Argument Instant asOf,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> ConfigRequests.configuration(keys, asOf))
        .flatMap(request -> backend.configuration(caller, request))
        .map(ConfigViews::parameters);
  }

  @QueryMapping
  Mono<ConfigViews.AgeThresholds> ageThresholds(
      @Argument Instant asOf, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> ConfigRequests.ageThresholds(asOf))
        .flatMap(request -> backend.ageThresholds(caller, request))
        .map(ConfigViews::ageThresholds);
  }

  @QueryMapping
  Mono<List<ConfigViews.FeatureAvailability>> featureAvailability(
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return backend.featureAvailability(caller).map(ConfigViews::features);
  }

  @MutationMapping
  Mono<ConfigViews.AgeThresholdsUpdate> updateAgeThresholds(
      @Argument UpdateAgeThresholdsInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> ConfigRequests.update(input))
        .flatMap(request -> backend.updateAgeThresholds(caller, request))
        .map(ConfigViews::update);
  }
}
