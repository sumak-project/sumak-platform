package ec.gob.sumak.engagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Meeting aggregate and its value objects; synthetic values only. */
class MeetingTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

  static MeetingContent content(String title) {
    return new MeetingContent(
        new LocalizedText("PROXIMA", null),
        new LocalizedText(title, null),
        new LocalizedText("Casa Comunal", null),
        NOW.plusSeconds(86_400),
        false);
  }

  static MeetingActa acta() {
    return new MeetingActa(
        List.of(new ActaBlock(BlockKind.PARAGRAPH, new LocalizedText("Acuerdos", null))), null);
  }

  private static Meeting draft() {
    return Meeting.draft(UUID.randomUUID(), content("Asamblea"), NOW);
  }

  @Test
  void aNewMeetingIsADraftAtVersionOneWithNoAttendance() {
    var meeting = draft();
    assertThat(meeting.status()).isEqualTo(MeetingStatus.DRAFT);
    assertThat(meeting.rowVersion()).isEqualTo(1);
    assertThat(meeting.attendanceCount()).isZero();
    assertThat(meeting.publishedAt()).isEmpty();
  }

  @Test
  void publishSetsTheDateOnceAndOnlyFromDraft() {
    var published = draft().publish(NOW);
    assertThat(published.status()).isEqualTo(MeetingStatus.PUBLISHED);
    assertThat(published.publishedAt()).contains(NOW);
    assertThatThrownBy(() -> published.publish(NOW))
        .isInstanceOf(MeetingStateException.class)
        .extracting("reason")
        .isEqualTo(MeetingStateException.Reason.NOT_PUBLISHABLE);
  }

  @Test
  void aCancelledMeetingIsFinal() {
    var cancelled = draft().publish(NOW).cancel(NOW.plusSeconds(5));
    assertThat(cancelled.status()).isEqualTo(MeetingStatus.CANCELLED);
    assertThatThrownBy(() -> cancelled.revise(content("Otra"), NOW))
        .isInstanceOf(MeetingStateException.class)
        .extracting("reason")
        .isEqualTo(MeetingStateException.Reason.NOT_EDITABLE);
    assertThatThrownBy(() -> cancelled.cancel(NOW)).isInstanceOf(MeetingStateException.class);
    assertThatThrownBy(() -> cancelled.withActa(acta(), NOW))
        .isInstanceOf(MeetingStateException.class);
  }

  @Test
  void theActaIsHiddenFromCitizensUntilItIsPublished() {
    var withActa = draft().publish(NOW).withActa(acta(), NOW);
    assertThat(withActa.acta()).isPresent();
    assertThat(withActa.forCitizens().acta()).isEmpty();
    var shown = withActa.publishActa(NOW);
    assertThat(shown.forCitizens().acta()).isPresent();
    assertThat(shown.actaPublishedAt()).contains(NOW);
  }

  @Test
  void theActaCanOnlyBePublishedOnAPublishedMeetingThatHasOne() {
    assertThatThrownBy(() -> draft().publishActa(NOW))
        .isInstanceOf(MeetingStateException.class)
        .extracting("reason")
        .isEqualTo(MeetingStateException.Reason.ACTA_NOT_PUBLISHABLE);
    assertThatThrownBy(() -> draft().publish(NOW).publishActa(NOW))
        .isInstanceOf(MeetingStateException.class);
    assertThatThrownBy(() -> draft().withActa(acta(), NOW).publishActa(NOW))
        .isInstanceOf(MeetingStateException.class);
  }

  @Test
  void everyChangeBumpsTheRowVersion() {
    var meeting = draft();
    assertThat(meeting.revise(content("B"), NOW).rowVersion()).isEqualTo(2);
    assertThat(meeting.withActa(acta(), NOW).rowVersion()).isEqualTo(2);
    assertThat(meeting.publish(NOW).rowVersion()).isEqualTo(2);
  }

  @Test
  void contentRejectsBlankOverlongAndMissingValues() {
    var ok = new LocalizedText("x", null);
    assertThatThrownBy(() -> new MeetingContent(ok, new LocalizedText(" ", null), ok, NOW, false))
        .isInstanceOf(InvalidContentException.class);
    assertThatThrownBy(
            () -> new MeetingContent(new LocalizedText("x".repeat(61), null), ok, ok, NOW, false))
        .isInstanceOf(InvalidContentException.class);
    assertThatThrownBy(() -> new MeetingContent(ok, ok, ok, null, false))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void anActaNeedsABlockOrAFileAndAtMostSixtyBlocks() {
    assertThatThrownBy(() -> new MeetingActa(List.of(), null))
        .isInstanceOf(InvalidContentException.class);
    assertThat(new MeetingActa(List.of(), UUID.randomUUID()).mediaFileId()).isPresent();
    var many =
        java.util.Collections.nCopies(
            61, new ActaBlock(BlockKind.PARAGRAPH, new LocalizedText("p", null)));
    assertThatThrownBy(() -> new MeetingActa(many, null))
        .isInstanceOf(InvalidContentException.class);
  }
}
