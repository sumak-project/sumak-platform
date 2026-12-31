package ec.gob.sumak.engagement.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.engagement.domain.ActaBlock;
import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.MeetingActa;
import ec.gob.sumak.engagement.domain.MeetingContent;
import ec.gob.sumak.engagement.domain.MeetingStateException;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Meeting use cases over in-memory ports; synthetic values only. */
class MeetingServicesTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private final InMemoryStores stores = new InMemoryStores();
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final CreateMeetingService creation =
      new CreateMeetingService(
          stores.meetingRepository, stores.idempotency, stores.unitOfWork, clock);
  private final ManageMeetingService management =
      new ManageMeetingService(
          stores.meetingRepository, stores.idempotency, stores.unitOfWork, stores.outbox, clock);
  private final ManageMeetingActaService actas =
      new ManageMeetingActaService(
          stores.meetingRepository, stores.idempotency, stores.unitOfWork, stores.outbox, clock);
  private final MeetingQueryService queries = new MeetingQueryService(stores.meetingCatalog, clock);
  private final ConfirmAttendanceService attendance =
      new ConfirmAttendanceService(
          stores.meetingRepository, stores.attendance, stores.unitOfWork, clock);

  private static MeetingContent content(String title, Instant at) {
    return new MeetingContent(
        new LocalizedText("PROXIMA", null),
        new LocalizedText(title, null),
        new LocalizedText("Casa Comunal", null),
        at,
        false);
  }

  private static MeetingActa acta() {
    return new MeetingActa(
        List.of(new ActaBlock(BlockKind.PARAGRAPH, new LocalizedText("Acuerdos", null))), null);
  }

  private MeetingReceipt created(String title, Instant at) {
    return creation.create(new CreateMeetingCommand(UUID.randomUUID(), content(title, at)));
  }

  private MeetingReceipt published(String title, Instant at) {
    var draft = created(title, at);
    return management.publish(
        new MeetingCommand(UUID.randomUUID(), draft.meetingId(), draft.rowVersion()));
  }

  @Test
  void createStoresADraftAndIsIdempotent() {
    var command = new CreateMeetingCommand(UUID.randomUUID(), content("T", NOW));
    var first = creation.create(command);
    assertThat(creation.create(command)).isEqualTo(first);
    assertThat(first.status()).isEqualTo(MeetingStatus.DRAFT);
    assertThat(stores.meetings).hasSize(1);
  }

  @Test
  void reusingACommandIdWithOtherContentIsAConflict() {
    var id = UUID.randomUUID();
    creation.create(new CreateMeetingCommand(id, content("A", NOW)));
    assertThatThrownBy(() -> creation.create(new CreateMeetingCommand(id, content("B", NOW))))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void publishWritesOneEventInTheSameTransactionAndReplaysWithoutASecond() {
    var draft = created("T", NOW);
    int before = stores.transactions;
    var command = new MeetingCommand(UUID.randomUUID(), draft.meetingId(), draft.rowVersion());
    var receipt = management.publish(command);
    assertThat(receipt.status()).isEqualTo(MeetingStatus.PUBLISHED);
    assertThat(stores.transactions).isEqualTo(before + 1);
    assertThat(management.publish(command)).isEqualTo(receipt);
    assertThat(stores.events).hasSize(1);
    assertThat(stores.events.get(0).eventType()).isEqualTo("MeetingPublished");
  }

  @Test
  void aStaleVersionIsAConflictAndWritesNothing() {
    var draft = created("T", NOW);
    assertThatThrownBy(
            () ->
                management.publish(
                    new MeetingCommand(
                        UUID.randomUUID(), draft.meetingId(), draft.rowVersion() + 5)))
        .isInstanceOf(VersionConflictException.class);
    assertThat(stores.events).isEmpty();
  }

  @Test
  void updateAndCancelEmitTheirEventsAndACancelledMeetingCannotChange() {
    var draft = created("T", NOW);
    var updated =
        management.update(
            new UpdateMeetingCommand(
                UUID.randomUUID(), draft.meetingId(), draft.rowVersion(), content("Nuevo", NOW)));
    var cancelled =
        management.cancel(
            new MeetingCommand(UUID.randomUUID(), draft.meetingId(), updated.rowVersion()));
    assertThat(cancelled.status()).isEqualTo(MeetingStatus.CANCELLED);
    assertThat(stores.events)
        .extracting(e -> e.eventType())
        .containsExactly("MeetingContentChanged", "MeetingCancelled");
    assertThatThrownBy(
            () ->
                management.update(
                    new UpdateMeetingCommand(
                        UUID.randomUUID(),
                        draft.meetingId(),
                        cancelled.rowVersion(),
                        content("X", NOW))))
        .isInstanceOf(MeetingStateException.class);
  }

  @Test
  void unknownMeetingIsNotFound() {
    assertThatThrownBy(
            () -> management.publish(new MeetingCommand(UUID.randomUUID(), UUID.randomUUID(), 1)))
        .isInstanceOf(MeetingNotFoundException.class);
  }

  @Test
  void theActaIsPrivateUntilPublishedAndThenVisibleToCitizens() {
    var meeting = published("T", NOW.plusSeconds(60));
    var withActa =
        actas.setActa(
            new SetMeetingActaCommand(
                UUID.randomUUID(), meeting.meetingId(), meeting.rowVersion(), acta()));
    var citizen = UUID.randomUUID();
    assertThat(queries.getPublished(meeting.meetingId(), citizen).meeting().acta()).isEmpty();
    assertThat(queries.get(meeting.meetingId()).meeting().acta()).isPresent();

    actas.publishActa(
        new MeetingCommand(UUID.randomUUID(), meeting.meetingId(), withActa.rowVersion()));
    assertThat(queries.getPublished(meeting.meetingId(), citizen).meeting().acta()).isPresent();
    assertThat(stores.events)
        .extracting(e -> e.eventType())
        .containsExactly("MeetingPublished", "MeetingActaChanged", "MeetingActaPublished");
  }

  @Test
  void publishedReadsNeverReturnADraftOrACancelledMeeting() {
    var draft = created("Draft", NOW);
    var cancelled = published("Cancelled", NOW);
    management.cancel(
        new MeetingCommand(UUID.randomUUID(), cancelled.meetingId(), cancelled.rowVersion()));
    var open = published("Open", NOW.plusSeconds(10));
    var page = queries.listPublished(UUID.randomUUID(), 10, "");
    assertThat(page.items()).extracting(e -> e.meeting().id()).containsExactly(open.meetingId());
    assertThatThrownBy(() -> queries.getPublished(draft.meetingId(), UUID.randomUUID()))
        .isInstanceOf(MeetingNotFoundException.class);
    assertThat(queries.list(Optional.empty(), 10, "").items()).hasSize(3);
  }

  @Test
  void publishedMeetingsListUpcomingFirstThenPastAndPage() {
    var past = published("Past", NOW.minusSeconds(3600));
    var later = published("Later", NOW.plusSeconds(7200));
    var soon = published("Soon", NOW.plusSeconds(600));
    var first = queries.listPublished(UUID.randomUUID(), 2, "");
    assertThat(first.items())
        .extracting(e -> e.meeting().id())
        .containsExactly(soon.meetingId(), later.meetingId());
    assertThat(first.nextToken()).isEqualTo("2");
    var second = queries.listPublished(UUID.randomUUID(), 2, first.nextToken());
    assertThat(second.items()).extracting(e -> e.meeting().id()).containsExactly(past.meetingId());
    assertThat(second.nextToken()).isEmpty();
    assertThatThrownBy(() -> queries.listPublished(UUID.randomUUID(), 51, ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> queries.listPublished(UUID.randomUUID(), 5, "x"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void confirmingAttendanceCountsOnceAndMarksTheCitizen() {
    var meeting = published("T", NOW.plusSeconds(60));
    var citizen = UUID.randomUUID();
    var other = UUID.randomUUID();
    assertThat(attendance.confirm(meeting.meetingId(), citizen).attendanceCount()).isEqualTo(1);
    assertThat(attendance.confirm(meeting.meetingId(), citizen).attendanceCount()).isEqualTo(1);
    assertThat(attendance.confirm(meeting.meetingId(), other).attendanceCount()).isEqualTo(2);
    assertThat(queries.getPublished(meeting.meetingId(), citizen).attended()).isTrue();
    assertThat(queries.getPublished(meeting.meetingId(), UUID.randomUUID()).attended()).isFalse();
    assertThat(queries.listPublished(citizen, 10, "").items().get(0).attended()).isTrue();
  }

  @Test
  void attendanceNeedsAPublishedMeeting() {
    var draft = created("T", NOW);
    assertThatThrownBy(() -> attendance.confirm(draft.meetingId(), UUID.randomUUID()))
        .isInstanceOf(MeetingNotFoundException.class);
    assertThatThrownBy(() -> attendance.confirm(UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(MeetingNotFoundException.class);
  }

  @Test
  void anAttendanceConfirmationDoesNotChangeTheRowVersion() {
    var meeting = published("T", NOW.plusSeconds(60));
    attendance.confirm(meeting.meetingId(), UUID.randomUUID());
    assertThat(queries.get(meeting.meetingId()).meeting().rowVersion())
        .isEqualTo(meeting.rowVersion());
  }
}
