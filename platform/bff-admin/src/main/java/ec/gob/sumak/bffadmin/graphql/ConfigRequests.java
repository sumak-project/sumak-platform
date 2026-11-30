package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.contracts.config.v1.AgeThresholdsRequest;
import ec.gob.sumak.contracts.config.v1.ConfigurationRequest;
import ec.gob.sumak.contracts.config.v1.UpdateAgeThresholdsRequest;
import java.time.Instant;
import java.util.List;

/**
 * Translates GraphQL arguments into config-svc requests. Only the shape of values is checked here;
 * domain rules, such as requiring at least one age, belong to config-svc.
 */
final class ConfigRequests {

  record UpdateAgeThresholdsInput(
      Integer registrationAge,
      Integer voteAge,
      Integer incidentAge,
      Instant effectiveFrom,
      int expectedVersion,
      String commandId) {}

  private ConfigRequests() {}

  static ConfigurationRequest.Builder configuration(List<String> keys, Instant asOf) {
    var request = ConfigurationRequest.newBuilder();
    if (keys != null) {
      request.addAllKeys(keys);
    }
    if (asOf != null) {
      request.setAsOf(Wire.timestamp(asOf));
    }
    return request;
  }

  static AgeThresholdsRequest.Builder ageThresholds(Instant asOf) {
    var request = AgeThresholdsRequest.newBuilder();
    if (asOf != null) {
      request.setAsOf(Wire.timestamp(asOf));
    }
    return request;
  }

  /** An omitted age stays absent on the wire, so it keeps its current value. */
  static UpdateAgeThresholdsRequest.Builder update(UpdateAgeThresholdsInput input) {
    var request =
        UpdateAgeThresholdsRequest.newBuilder()
            .setEffectiveFrom(Wire.timestamp(input.effectiveFrom()))
            .setExpectedVersion(input.expectedVersion())
            .setCommandId(Wire.uuid(input.commandId()));
    if (input.registrationAge() != null) {
      request.setRegistrationAge(input.registrationAge());
    }
    if (input.voteAge() != null) {
      request.setVoteAge(input.voteAge());
    }
    if (input.incidentAge() != null) {
      request.setIncidentAge(input.incidentAge());
    }
    return request;
  }
}
