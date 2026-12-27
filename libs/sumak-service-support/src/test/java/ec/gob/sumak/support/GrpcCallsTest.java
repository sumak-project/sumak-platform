package ec.gob.sumak.support;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.observability.ServiceTelemetry;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import io.opentelemetry.api.OpenTelemetry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class GrpcCallsTest {
  private static final class Recorder implements StreamObserver<String> {
    private final List<String> values = new ArrayList<>();
    private Throwable error;
    private boolean completed;

    @Override
    public void onNext(String value) {
      values.add(value);
    }

    @Override
    public void onError(Throwable failure) {
      error = failure;
    }

    @Override
    public void onCompleted() {
      completed = true;
    }
  }

  private final GrpcCalls calls =
      new GrpcCalls(
          LoggerFactory.getLogger(GrpcCallsTest.class),
          "synthetic.v1.Service",
          new ServiceTelemetry("synthetic-svc", OpenTelemetry.noop(), true),
          failure ->
              failure instanceof IllegalArgumentException
                  ? Status.INVALID_ARGUMENT.asRuntimeException()
                  : Status.INTERNAL.asRuntimeException());

  @Test
  void repliesWithTheResultAndCompletes() {
    var observer = new Recorder();

    calls.handle("Op", observer, () -> "ok");

    assertThat(observer.values).containsExactly("ok");
    assertThat(observer.completed).isTrue();
  }

  @Test
  void mapsFailuresThroughTheServiceMapper() {
    var rejected = new Recorder();
    var broken = new Recorder();

    calls.handle(
        "Op",
        rejected,
        () -> {
          throw new IllegalArgumentException("synthetic");
        });
    calls.handle(
        "Op",
        broken,
        () -> {
          throw new IllegalStateException("synthetic");
        });

    assertThat(((StatusRuntimeException) rejected.error).getStatus().getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(((StatusRuntimeException) broken.error).getStatus().getCode())
        .isEqualTo(Status.Code.INTERNAL);
    assertThat(rejected.completed).isFalse();
  }
}
