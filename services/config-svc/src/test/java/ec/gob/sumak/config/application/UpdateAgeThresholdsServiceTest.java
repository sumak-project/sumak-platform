package ec.gob.sumak.config.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.config.adapter.out.InMemoryConfigurationPublicationStore;
import ec.gob.sumak.config.application.AgeThresholdUpdateRejectedException.Reason;
import ec.gob.sumak.config.application.port.ConfigurationHistory;
import ec.gob.sumak.config.application.port.ConfigurationParameterRepository;
import ec.gob.sumak.config.application.port.ConfigurationPublicationStore;
import ec.gob.sumak.config.application.port.DuplicateParameterKeyException;
import ec.gob.sumak.config.application.port.IdempotencyConflictException;
import ec.gob.sumak.config.application.port.StaleConfigurationVersionException;
import ec.gob.sumak.config.domain.ConfigurationParameter;
import ec.gob.sumak.config.domain.ConfigurationRuleRevision;
import ec.gob.sumak.config.domain.ParameterValue;
import ec.gob.sumak.config.domain.ParameterValueType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Update decisions in isolation. Synthetic ages and bounds with no policy meaning. */
class UpdateAgeThresholdsServiceTest {
  private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
  private static final Instant LATER = NOW.plusSeconds(3600);
  private static final UUID ACTOR = UUID.fromString("99999999-9999-9999-9999-999999999999");
  private static final String RULE_CODE = "AGE_THRESHOLDS";
  private static final AgeBounds BOUNDS = new AgeBounds(11, 97);

  private final FakeStore store = new FakeStore();
  private final FakeParameters parameters = new FakeParameters();

  @Test
  void firstPublicationRegistersTheParameterAndPublishesEveryAge() {
    var revision = update(BOUNDS, NOW, command(0, NOW, 13, 17, 19));

    assertThat(revision.version()).isEqualTo(1);
    assertThat(revision.approvedByRef()).isEqualTo(ACTOR);
    assertThat(values(revision)).isEqualTo(ages(13, 17, 19));
    assertThat(parameters.registered)
        .singleElement()
        .satisfies(
            parameter -> {
              assertThat(parameter.key()).isEqualTo(RULE_CODE);
              assertThat(parameter.valueType()).isEqualTo(ParameterValueType.INTEGER_SET);
            });
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "-",
      value = {"-, 17, 19", "13, -, 19", "13, 17, -"})
  void firstPublicationNeedsAllThreeAges(Integer registration, Integer vote, Integer incident) {
    assertRejected(
        BOUNDS, command(0, NOW, registration, vote, incident), Reason.INCOMPLETE_FIRST_PUBLICATION);
  }

  @Test
  void omittedAgesKeepTheValueOfTheExpectedVersion() {
    update(BOUNDS, NOW, command(0, NOW, 13, 17, 19));

    var revision = update(BOUNDS, NOW, command(1, LATER, null, 23, null));

    assertThat(revision.version()).isEqualTo(2);
    assertThat(values(revision)).isEqualTo(ages(13, 23, 19));
    assertThat(parameters.registered).hasSize(1);
  }

  @Test
  void agesAtBothBoundsAreAccepted() {
    var revision = update(BOUNDS, NOW, command(0, NOW, 11, 97, 11));

    assertThat(values(revision)).isEqualTo(ages(11, 97, 11));
  }

  @ParameterizedTest
  @CsvSource({
    "10, 17, 19",
    "98, 17, 19",
    "13, 10, 19",
    "13, 98, 19",
    "13, 17, 10",
    "13, 17, 98",
    "-1, 17, 19"
  })
  void anyAgeOutsideTheBoundsIsRejected(int registration, int vote, int incident) {
    assertRejected(BOUNDS, command(0, NOW, registration, vote, incident), Reason.AGE_OUT_OF_BOUNDS);
  }

  @Test
  void aKeptAgeIsCheckedAgainstTheCurrentBounds() {
    update(BOUNDS, NOW, command(0, NOW, 13, 17, 19));

    assertThatThrownBy(() -> update(new AgeBounds(15, 97), NOW, command(1, LATER, null, 23, null)))
        .isInstanceOfSatisfying(
            AgeThresholdUpdateRejectedException.class,
            failure -> assertThat(failure.reason()).isEqualTo(Reason.AGE_OUT_OF_BOUNDS));
    assertThat(store.history(RULE_CODE)).hasSize(1);
  }

  @Test
  void withoutConfiguredBoundsEveryNewChangeIsRefused() {
    assertRejected(null, command(0, NOW, 13, 17, 19), Reason.BOUNDS_NOT_CONFIGURED);
  }

  @Test
  void effectiveDateBeforeThePublicationInstantIsRejected() {
    assertRejected(
        BOUNDS, command(0, NOW.minusSeconds(1), 13, 17, 19), Reason.EFFECTIVE_FROM_IN_PAST);
  }

  @Test
  void unknownExpectedVersionIsStaleAndWritesNothing() {
    update(BOUNDS, NOW, command(0, NOW, 13, 17, 19));

    assertThatThrownBy(() -> update(BOUNDS, NOW, command(7, LATER, 23, null, null)))
        .isInstanceOf(StaleConfigurationVersionException.class);
    assertThat(store.history(RULE_CODE)).hasSize(1);
  }

  @Test
  void expectedVersionThatIsNotAnIntegerSetIsInvalid() {
    store.publish(
        new PublishConfigurationRuleCommand(
            UUID.randomUUID(),
            ACTOR,
            UUID.randomUUID(),
            RULE_CODE,
            0,
            new ParameterValue.TextValue("synthetic"),
            NOW),
        NOW);

    assertThatThrownBy(() -> update(BOUNDS, NOW, command(1, LATER, 23, null, null)))
        .isInstanceOf(InvalidAgeThresholdsException.class);
    assertThat(store.history(RULE_CODE)).hasSize(1);
  }

  @Test
  void repeatedCommandKeepsItsFirstResultAfterTheDateHasPassedAndWithoutBounds() {
    var command = command(0, NOW, 13, 17, 19);
    var first = update(BOUNDS, NOW, command);

    assertThat(update(null, LATER, command)).isEqualTo(first);
    assertThat(store.history(RULE_CODE)).containsExactly(first);
  }

  @Test
  void sameCommandIdWithAnotherChangeConflicts() {
    var command = command(0, NOW, 13, 17, 19);
    update(BOUNDS, NOW, command);
    var changed = new UpdateAgeThresholdsCommand(command.commandId(), ACTOR, 23, 17, 19, NOW, 0);

    assertThatThrownBy(() -> update(BOUNDS, NOW, changed))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(store.history(RULE_CODE)).hasSize(1);
  }

  @Test
  void parameterRegisteredMeanwhileDoesNotStopTheFirstPublication() {
    parameters.registeredMeanwhile = true;

    assertThat(update(BOUNDS, NOW, command(0, NOW, 13, 17, 19)).version()).isEqualTo(1);
  }

  @Test
  void commandRequiresAnAgeIdentifiersDateAndANonNegativeVersion() {
    assertThatThrownBy(() -> command(0, NOW, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command(-1, NOW, 13, 17, 19))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> command(0, null, 13, 17, 19)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new UpdateAgeThresholdsCommand(null, ACTOR, 13, 17, 19, NOW, 0))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(
            () -> new UpdateAgeThresholdsCommand(UUID.randomUUID(), null, 13, 17, 19, NOW, 0))
        .isInstanceOf(NullPointerException.class);
  }

  private void assertRejected(AgeBounds bounds, UpdateAgeThresholdsCommand command, Reason reason) {
    assertThatThrownBy(() -> update(bounds, NOW, command))
        .isInstanceOfSatisfying(
            AgeThresholdUpdateRejectedException.class,
            failure -> assertThat(failure.reason()).isEqualTo(reason));
    assertThat(store.history(RULE_CODE)).isEmpty();
    assertThat(parameters.registered).isEmpty();
  }

  private ConfigurationRuleRevision update(
      AgeBounds bounds, Instant now, UpdateAgeThresholdsCommand command) {
    var clock = Clock.fixed(now, ZoneOffset.UTC);
    return new UpdateAgeThresholdsService(
            parameters, store, new PublishConfigurationRuleService(store, clock), bounds, clock)
        .update(command);
  }

  private static UpdateAgeThresholdsCommand command(
      long expectedVersion,
      Instant effectiveFrom,
      Integer registration,
      Integer vote,
      Integer incident) {
    return new UpdateAgeThresholdsCommand(
        UUID.randomUUID(), ACTOR, registration, vote, incident, effectiveFrom, expectedVersion);
  }

  private static Map<String, Long> values(ConfigurationRuleRevision revision) {
    return ((ParameterValue.IntegerSetValue) revision.value()).values();
  }

  private static Map<String, Long> ages(long registration, long vote, long incident) {
    return Map.of("registrationAge", registration, "voteAge", vote, "incidentAge", incident);
  }

  /** The in-memory publication store plus the command receipts that the history port exposes. */
  private static final class FakeStore
      implements ConfigurationPublicationStore, ConfigurationHistory {
    private final InMemoryConfigurationPublicationStore delegate =
        new InMemoryConfigurationPublicationStore();
    private final Map<UUID, String> digests = new HashMap<>();
    private final Map<UUID, ConfigurationRuleRevision> results = new HashMap<>();

    @Override
    public ConfigurationRuleRevision publish(
        PublishConfigurationRuleCommand command, Instant publishedAt) {
      var result = delegate.publish(command, publishedAt);
      digests.put(command.commandId(), command.requestDigest());
      results.put(command.commandId(), result);
      return result;
    }

    @Override
    public List<ConfigurationRuleRevision> history(String ruleKey) {
      return delegate.history(ruleKey);
    }

    @Override
    public Optional<ConfigurationRuleRevision> replay(PublishConfigurationRuleCommand command) {
      var digest = digests.get(command.commandId());
      if (digest != null && !digest.equals(command.requestDigest())) {
        throw new IdempotencyConflictException("synthetic conflict");
      }
      return Optional.ofNullable(results.get(command.commandId()));
    }
  }

  private static final class FakeParameters implements ConfigurationParameterRepository {
    private final List<ConfigurationParameter> registered = new ArrayList<>();
    private boolean registeredMeanwhile;

    @Override
    public void register(ConfigurationParameter parameter) {
      if (registeredMeanwhile) {
        throw new DuplicateParameterKeyException(parameter.key());
      }
      registered.add(parameter);
    }

    @Override
    public Optional<ConfigurationParameter> findByKey(String key) {
      return registered.stream().filter(parameter -> parameter.key().equals(key)).findFirst();
    }
  }
}
