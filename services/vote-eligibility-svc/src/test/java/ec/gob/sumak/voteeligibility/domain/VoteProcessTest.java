package ec.gob.sumak.voteeligibility.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Invariants of the VoteProcess aggregate (synthetic values only). */
class VoteProcessTest {
  private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
  private static final Instant OPENS = Instant.parse("2027-01-10T08:00:00Z");
  private static final Instant CLOSES = Instant.parse("2027-01-12T20:00:00Z");

  private static VoteOption option(UUID program) {
    return VoteOption.create(UUID.randomUUID(), program, UUID.randomUUID(), "Park renovation", NOW);
  }

  private static VoteProcess draft(Instant opens, Instant closes, List<VoteOption> options) {
    return VoteProcess.draft(
        UUID.randomUUID(),
        "Participatory budget 2027",
        opens,
        closes,
        UUID.randomUUID(),
        "blind-v0",
        null,
        options,
        NOW);
  }

  @Test
  void newProcessIsDraftAtVersionOne() {
    var process = draft(OPENS, CLOSES, List.of(option(UUID.randomUUID())));
    assertThat(process.status()).isEqualTo(VoteProcessStatus.DRAFT);
    assertThat(process.rowVersion()).isEqualTo(1L);
    assertThat(process.options()).hasSize(1);
    assertThat(process.createdAt()).isEqualTo(NOW);
    assertThat(process.territoryVersionRef()).isEmpty();
  }

  @Test
  void closesAtMustBeAfterOpensAt() {
    var options = List.of(option(UUID.randomUUID()));
    assertThatThrownBy(() -> draft(CLOSES, OPENS, options))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> draft(OPENS, OPENS, options))
        .isInstanceOf(InvalidVoteProcessException.class);
  }

  @Test
  void atLeastOneEnabledOptionIsRequired() {
    assertThatThrownBy(() -> draft(OPENS, CLOSES, List.of()))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> draft(OPENS, CLOSES, List.of(option(UUID.randomUUID()).disabled(NOW))))
        .isInstanceOf(InvalidVoteProcessException.class);
  }

  @Test
  void programRefIsUniquePerProcess() {
    var program = UUID.randomUUID();
    assertThatThrownBy(() -> draft(OPENS, CLOSES, List.of(option(program), option(program))))
        .isInstanceOf(InvalidVoteProcessException.class)
        .hasMessageNotContaining(program.toString());
  }

  @Test
  void titleProtocolAndLabelAreBounded() {
    var options = List.of(option(UUID.randomUUID()));
    assertThatThrownBy(
            () ->
                VoteProcess.draft(
                    UUID.randomUUID(),
                    " ",
                    OPENS,
                    CLOSES,
                    UUID.randomUUID(),
                    "p",
                    null,
                    options,
                    NOW))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(
            () ->
                VoteProcess.draft(
                    UUID.randomUUID(),
                    "x".repeat(221),
                    OPENS,
                    CLOSES,
                    UUID.randomUUID(),
                    "p",
                    null,
                    options,
                    NOW))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(
            () ->
                VoteOption.create(UUID.randomUUID(), UUID.randomUUID(), null, "x".repeat(201), NOW))
        .isInstanceOf(InvalidVoteProcessException.class);
  }

  @Test
  void optionsAreDefensivelyCopied() {
    var list = new java.util.ArrayList<>(List.of(option(UUID.randomUUID())));
    var process = draft(OPENS, CLOSES, list);
    list.clear();
    assertThat(process.options()).hasSize(1);
    assertThatThrownBy(() -> process.options().clear())
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void toStringExposesNoReferencesOrLabels() {
    var process = draft(OPENS, CLOSES, List.of(option(UUID.randomUUID())));
    assertThat(process.toString())
        .doesNotContain("Park renovation")
        .doesNotContain("Participatory");
  }

  private static final String HASH = "a".repeat(64);

  @Test
  void openMovesADraftToOpenWithTheSnapshotHashAndBumpsTheVersion() {
    var process = draft(OPENS, CLOSES, List.of(option(UUID.randomUUID())));
    var later = NOW.plusSeconds(60);
    var opened = process.open(HASH, later);
    assertThat(opened.status()).isEqualTo(VoteProcessStatus.OPEN);
    assertThat(opened.snapshotHash()).contains(HASH);
    assertThat(opened.rowVersion()).isEqualTo(2L);
    assertThat(opened.updatedAt()).isEqualTo(later);
    assertThat(opened.id()).isEqualTo(process.id());
    assertThat(process.status()).isEqualTo(VoteProcessStatus.DRAFT);
    assertThat(process.snapshotHash()).isEmpty();
  }

  @Test
  void openIsOnlyAllowedFromDraft() {
    var opened = draft(OPENS, CLOSES, List.of(option(UUID.randomUUID()))).open(HASH, NOW);
    assertThatThrownBy(() -> opened.open(HASH, NOW)).isInstanceOf(VoteProcessStateException.class);
  }

  @Test
  void openRequiresALowercaseSha256Hash() {
    var process = draft(OPENS, CLOSES, List.of(option(UUID.randomUUID())));
    assertThatThrownBy(() -> process.open("not-a-hash", NOW))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> process.open("A".repeat(64), NOW))
        .isInstanceOf(InvalidVoteProcessException.class);
    assertThatThrownBy(() -> process.open(null, NOW)).isInstanceOf(NullPointerException.class);
  }
}
