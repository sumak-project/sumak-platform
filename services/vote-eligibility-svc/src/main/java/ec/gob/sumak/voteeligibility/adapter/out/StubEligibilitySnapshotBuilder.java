package ec.gob.sumak.voteeligibility.adapter.out;

import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshot;
import ec.gob.sumak.voteeligibility.application.port.EligibilitySnapshotBuilder;
import ec.gob.sumak.voteeligibility.domain.VoteProcess;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SCOPED EXCEPTION (SCRUM-408): a stand-in for the real eligibility snapshot. The real one needs
 * the registry-svc CheckEligibility integration and the signing protocol (ADR-0025), which are
 * later slices. This builder is deterministic and process-level only: it hashes the frozen
 * definition of the process (window, rule, protocol, enabled options) and reports an UNSIGNED
 * placeholder as {@code signedSnapshot} and {@code publicKey}. The urna stores both as received and
 * verifies neither yet. It must be replaced before any real vote; it is not a security control.
 */
public final class StubEligibilitySnapshotBuilder implements EligibilitySnapshotBuilder {
  static final String STUB_MARKER = "STUB-UNSIGNED-SNAPSHOT-V1";
  private static final Logger LOG = LoggerFactory.getLogger(StubEligibilitySnapshotBuilder.class);

  @Override
  public EligibilitySnapshot build(VoteProcess process) {
    var options =
        process.options().stream()
            .filter(o -> o.enabled())
            .sorted(Comparator.comparing(o -> o.id().toString()))
            .map(o -> o.id() + "," + o.parishRef().map(Object::toString).orElse(""))
            .collect(Collectors.joining(";"));
    var canonical =
        String.join(
            "|",
            STUB_MARKER,
            process.id().toString(),
            process.ruleRef().toString(),
            process.protocolVersion(),
            process.opensAt().toString(),
            process.closesAt().toString(),
            options);
    var bytes = canonical.getBytes(StandardCharsets.UTF_8);
    var hash = HexFormat.of().formatHex(sha256(bytes));
    LOG.atDebug()
        .addKeyValue("operation", "build_eligibility_snapshot")
        .log("stub snapshot built for vote process {}", process.id());
    return new EligibilitySnapshot(bytes, hash, STUB_MARKER.getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] sha256(byte[] bytes) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(bytes);
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 is unavailable", missing);
    }
  }
}
