package ec.gob.sumak.works.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.works.application.port.Caller;
import ec.gob.sumak.works.application.port.CallerRejectedException;
import ec.gob.sumak.works.application.port.InstitutionalRole;
import ec.gob.sumak.works.application.port.RoleGrant;
import ec.gob.sumak.works.domain.VoucherState;
import ec.gob.sumak.works.domain.WorkNotPublishedException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegisterPaymentVoucherServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-27T10:00:00.123456789Z");

  private final InMemoryWorks works = new InMemoryWorks();
  private final InMemoryVouchers vouchers = new InMemoryVouchers();
  private final RegisterPaymentVoucherService service =
      new RegisterPaymentVoucherService(
          works, vouchers, vouchers, works, Clock.fixed(NOW, ZoneOffset.UTC), UUID::randomUUID);
  private final UUID parish = UUID.randomUUID();

  private static Caller admin(String scope) {
    return new Caller(
        UUID.randomUUID(),
        List.of(new RoleGrant(InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR, scope)));
  }

  private RegisterPaymentVoucherCommand command(UUID work, String amount) {
    return new RegisterPaymentVoucherCommand(
        UUID.randomUUID(), work, UUID.randomUUID(), UUID.randomUUID(), new BigDecimal(amount));
  }

  @Test
  void aPublishedWorkRegistersAVoucherAndEmitsTheEvent() {
    var work = works.publishedAt(parish, NOW);
    var command = command(work.id(), "250.75");

    var result = service.register(command, admin("GLOBAL"));

    assertThat(result.state()).isEqualTo(VoucherState.PENDING_FUNDS);
    assertThat(result.version()).isEqualTo(1);
    assertThat(vouchers.byRequest).containsKey(command.requestRef());
    assertThat(vouchers.events)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.certificateRef()).isEqualTo(command.certificateRef());
              assertThat(event.workRef()).isEqualTo(work.id());
              assertThat(event.lineRef()).isEqualTo(command.lineRef());
              assertThat(event.requestRef()).isEqualTo(command.requestRef());
              assertThat(event.claimedAmount()).isEqualTo(new BigDecimal("250.75"));
              assertThat(event.version()).isEqualTo(1);
              assertThat(event.occurredAt())
                  .isEqualTo(Instant.parse("2026-12-27T10:00:00.123456Z"));
            });
  }

  @Test
  void aDraftWorkIsRefused() {
    var work = works.draft(parish);

    assertThatThrownBy(() -> service.register(command(work.id(), "1.00"), admin("GLOBAL")))
        .isInstanceOf(WorkNotPublishedException.class);
    assertThat(vouchers.events).isEmpty();
  }

  @Test
  void anUnknownWorkIsRefused() {
    assertThatThrownBy(() -> service.register(command(UUID.randomUUID(), "1.00"), admin("GLOBAL")))
        .isInstanceOf(WorkNotFoundException.class);
  }

  @Test
  void aScopeOutsideTheWorkIsDenied() {
    var work = works.publishedAt(parish, NOW);

    assertThatThrownBy(
            () -> service.register(command(work.id(), "1.00"), admin("GEO:" + UUID.randomUUID())))
        .isInstanceOf(CallerRejectedException.class);
    assertThat(vouchers.events).isEmpty();
  }

  @Test
  void replayingTheSameRequestReturnsTheFirstAnswerWithoutASecondEvent() {
    var work = works.publishedAt(parish, NOW);
    var command = command(work.id(), "10.00");

    var first = service.register(command, admin("GLOBAL"));
    var replay = service.register(command, admin("GLOBAL"));

    assertThat(replay).isEqualTo(first);
    assertThat(vouchers.events).hasSize(1);
  }

  @Test
  void theSameRequestRefWithAnotherAmountIsAConflict() {
    var work = works.publishedAt(parish, NOW);
    var first = command(work.id(), "10.00");
    service.register(first, admin("GLOBAL"));
    var other =
        new RegisterPaymentVoucherCommand(
            first.certificateRef(),
            first.workRef(),
            first.lineRef(),
            first.requestRef(),
            new BigDecimal("11.00"));

    assertThatThrownBy(() -> service.register(other, admin("GLOBAL")))
        .isInstanceOf(IdempotencyConflictException.class);
    assertThat(vouchers.events).hasSize(1);
  }

  @Test
  void aCertificateAlreadyRegisteredUnderAnotherRequestIsAConflict() {
    var work = works.publishedAt(parish, NOW);
    var first = command(work.id(), "10.00");
    service.register(first, admin("GLOBAL"));
    var other =
        new RegisterPaymentVoucherCommand(
            first.certificateRef(),
            first.workRef(),
            first.lineRef(),
            UUID.randomUUID(),
            new BigDecimal("10.00"));

    assertThatThrownBy(() -> service.register(other, admin("GLOBAL")))
        .isInstanceOf(IdempotencyConflictException.class);
  }

  @Test
  void anInvalidAmountIsRefusedBeforeAnyWrite() {
    var work = works.publishedAt(parish, NOW);

    assertThatThrownBy(() -> service.register(command(work.id(), "0.001"), admin("GLOBAL")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(vouchers.byRequest).isEmpty();
  }
}
