package ec.gob.sumak.ballot.application;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeIdempotency;
import ec.gob.sumak.ballot.application.InstallBallotSnapshotServiceTest.FakeSnapshots;
import ec.gob.sumak.ballot.application.SealBallotSetServiceTest.FakeBallots;
import ec.gob.sumak.ballot.application.SealBallotSetServiceTest.FakeOutbox;
import ec.gob.sumak.ballot.application.SealBallotSetServiceTest.FakeSeals;
import ec.gob.sumak.ballot.application.port.UnitOfWork;
import ec.gob.sumak.ballot.domain.BallotOptionSnapshot;
import ec.gob.sumak.ballot.domain.BallotProcessSnapshot;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The seal logs the lifecycle at process level only: never a ballot digest or the manifest set. */
class SealLoggingSecurityTest {
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger("ec.gob.sumak.ballot");

  @BeforeEach
  void capture() {
    logger.setLevel(Level.DEBUG);
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void release() {
    logger.detachAppender(appender);
  }

  @Test
  void sealLogsNeverCarryBallotDigestsKeysOrTheSnapshotHash() {
    var snapshots = new FakeSnapshots();
    var process = UUID.fromString("11111111-1111-4111-8111-111111111111");
    var closes = Instant.parse("2027-02-01T20:00:00Z");
    snapshots.addIfAbsent(
        BallotProcessSnapshot.install(
            process,
            "rule-1",
            "proto-1",
            new byte[] {(byte) 0xAB, (byte) 0xCD},
            "c".repeat(64),
            new byte[] {(byte) 0xEF},
            closes.minusSeconds(3600),
            closes,
            List.of(new BallotOptionSnapshot(UUID.randomUUID(), null))));
    var ballots = new FakeBallots();
    ballots.digests.add(new byte[] {(byte) 0x5E, (byte) 0xA1});
    var service =
        new SealBallotSetService(
            snapshots,
            new FakeSeals(),
            ballots,
            new FakeOutbox(),
            new FakeIdempotency(),
            new UnitOfWork() {
              @Override
              public <T> T execute(Supplier<T> work) {
                return work.get();
              }
            },
            Clock.fixed(closes.plusSeconds(5), ZoneOffset.UTC));

    var receipt =
        service.seal(new SealBallotSetCommand(UUID.randomUUID(), process, "c".repeat(64)));

    var text = new StringBuilder();
    appender.list.forEach(
        event -> {
          text.append(event.getFormattedMessage());
          event.getKeyValuePairs().forEach(pair -> text.append(' ').append(pair.value));
        });
    assertThat(appender.list).isNotEmpty();
    assertThat(text.toString())
        .doesNotContain("5ea1")
        .doesNotContain("abcd")
        .doesNotContain("c".repeat(64))
        .doesNotContain(receipt.manifestHash());
  }
}
