package ec.gob.sumak.identity.infrastructure.telemetry;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Signal for a gRPC call that failed unexpectedly. It accepts no failure: its message may carry
 * identifiers.
 */
public final class GrpcFailureLog {
  private static final Logger LOG = LoggerFactory.getLogger("identity.grpc");

  private GrpcFailureLog() {}

  public static void internal() {
    LOG.atError()
        .addKeyValue("error_code", IdentityErrorCode.INTERNAL.name())
        .log("identity grpc call failed");
  }
}
