package ec.gob.sumak.bffadmin.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.contracts.notification.v1.GetTelegramLinkStatusRequest;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** The notification backend is optional and its deadlines are bounded. */
class NotificationBackendSettingsTest {
  private static final Duration OK = Duration.ofSeconds(1);

  @Test
  void withoutAServiceTokenEveryOperationIsUnavailableAndStartupWorks() {
    var caller = CallContext.accepted("synthetic-user-token", "id", GrpcClient.requestDeadline());
    for (String token : new String[] {null, "", "  "}) {
      try (var backend =
          new NotificationBackend("localhost:1", token, OK, OK, OpenTelemetry.noop())) {
        assertThatThrownBy(
                () ->
                    backend
                        .telegramLinkStatus(caller, GetTelegramLinkStatusRequest.newBuilder())
                        .block())
            .isInstanceOfSatisfying(
                ApiError.class,
                error -> assertThat(error.code()).isEqualTo(ApiError.Code.UNAVAILABLE));
      }
    }
  }

  @Test
  void unboundedDeadlinesFailStartup() {
    assertThatThrownBy(
            () ->
                new NotificationBackend(
                    "localhost:1", "t", Duration.ofSeconds(6), OK, OpenTelemetry.noop()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
