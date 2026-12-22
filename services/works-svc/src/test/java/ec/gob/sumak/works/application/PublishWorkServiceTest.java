package ec.gob.sumak.works.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CallerRejectedException;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import ec.gob.sumak.works.domain.WorkNotPublishableException;
import ec.gob.sumak.works.domain.WorkStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PublishWorkServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-19T10:00:00.123456789Z");

  private final InMemoryWorks store = new InMemoryWorks();
  private final PublishWorkService service =
      new PublishWorkService(store, store, store, store, Clock.fixed(NOW, ZoneOffset.UTC));
  private final UUID parish = UUID.randomUUID();

  private static Caller publisher(String scope) {
    return new Caller(
        UUID.randomUUID(),
        List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, scope)));
  }

  private PublishWorkCommand command(UUID work, long version) {
    return new PublishWorkCommand(work, version, UUID.randomUUID(), null);
  }

  @Test
  void publicationStoresStateCommandAndEventWithMicrosecondTime() {
    var work = store.draft(parish);
    var incident = UUID.randomUUID();

    var result =
        service.publish(
            new PublishWorkCommand(work.id(), 1, UUID.randomUUID(), incident), publisher("GLOBAL"));

    assertThat(result).isEqualTo(new PublicationResult(work.id(), 1, 2));
    assertThat(store.works.get(work.id()).status()).isEqualTo(WorkStatus.PLANNED);
    assertThat(store.commands).hasSize(1);
    assertThat(store.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.workRef()).isEqualTo(work.id());
              assertThat(event.parishRef()).isEqualTo(parish);
              assertThat(event.aggregateVersion()).isEqualTo(2);
              assertThat(event.publicationVersion()).isEqualTo(1);
              assertThat(event.incidentRef()).isEqualTo(incident);
              assertThat(event.occurredAt())
                  .isEqualTo(Instant.parse("2026-12-19T10:00:00.123456Z"));
            });
  }

  @Test
  void replayingACommandReturnsTheFirstAnswerWithoutASecondEvent() {
    var work = store.draft(parish);
    var caller = publisher("GLOBAL");
    var command = command(work.id(), 1);

    var first = service.publish(command, caller);
    var replay = service.publish(command, caller);

    assertThat(replay).isEqualTo(first);
    assertThat(store.events).hasSize(1);
  }

  @Test
  void reusingACommandIdForAnotherRequestIsAConflict() {
    var work = store.draft(parish);
    var caller = publisher("GLOBAL");
    var command = command(work.id(), 1);
    service.publish(command, caller);
    var other = new PublishWorkCommand(work.id(), 1, command.commandId(), UUID.randomUUID());

    assertThatThrownBy(() -> service.publish(other, caller))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(store.events).hasSize(1);
  }

  @Test
  void staleVersionUnknownWorkAndAlreadyPublishedWorkAreRefused() {
    var work = store.draft(parish);
    var caller = publisher("GLOBAL");

    assertThatThrownBy(() -> service.publish(command(work.id(), 7), caller))
        .isInstanceOf(StaleWorkVersionException.class);
    assertThatThrownBy(() -> service.publish(command(UUID.randomUUID(), 1), caller))
        .isInstanceOf(WorkNotFoundException.class);
    service.publish(command(work.id(), 1), caller);
    assertThatThrownBy(() -> service.publish(command(work.id(), 2), caller))
        .isInstanceOf(WorkNotPublishableException.class);
    assertThat(store.events).hasSize(1);
  }

  @Test
  void theScopeMustCoverTheWork() {
    var work = store.draft(parish);

    assertThatThrownBy(
            () -> service.publish(command(work.id(), 1), publisher("GEO:" + UUID.randomUUID())))
        .isInstanceOf(CallerRejectedException.class);
    assertThat(store.events).isEmpty();
    assertThat(service.publish(command(work.id(), 1), publisher("GEO:" + parish)).version())
        .isEqualTo(2);
    var second = store.draft(parish);
    assertThat(service.publish(command(second.id(), 1), publisher("WORKS:" + second.id())))
        .isNotNull();
  }

  @Test
  void theExpectedVersionMustBePositive() {
    assertThatThrownBy(() -> command(UUID.randomUUID(), 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
