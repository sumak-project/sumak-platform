package ec.gob.sumak.budget.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.budget.BudgetServiceApplication;
import ec.gob.sumak.budget.adapter.in.BudgetGrpcServer;
import ec.gob.sumak.contracts.budget.v1.BudgetServiceGrpc;
import ec.gob.sumak.contracts.budget.v1.PublishedBudgetsRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.testcontainers.containers.PostgreSQLContainer;

/** Boots the real service: wiring, runtime role and a listener that refuses anonymous calls. */
class BudgetApplicationBootIT {

  @Test
  void bootsAndRefusesAnonymousCalls() throws Exception {
    try (var postgres = new PostgreSQLContainer<>("postgres:16.16-alpine")) {
      postgres.start();
      BudgetDatabase.prepare(postgres);
      try (var context =
          SpringApplication.run(
              BudgetServiceApplication.class,
              "--server.port=0",
              "--sumak.budget.grpc.port=0",
              "--BUDGET_DB_URL=" + BudgetDatabase.url(postgres),
              "--BUDGET_DB_USERNAME=" + BudgetDatabase.RUNTIME_USER,
              "--BUDGET_DB_PASSWORD=" + BudgetDatabase.RUNTIME_PASSWORD)) {
        var channel =
            NettyChannelBuilder.forAddress(
                    "127.0.0.1", context.getBean(BudgetGrpcServer.class).port())
                .usePlaintext()
                .build();
        try {
          var stub = BudgetServiceGrpc.newBlockingStub(channel);
          assertThatThrownBy(
                  () -> stub.publishedBudgets(PublishedBudgetsRequest.getDefaultInstance()))
              .isInstanceOfSatisfying(
                  StatusRuntimeException.class,
                  failure ->
                      assertThat(failure.getStatus().getCode())
                          .isEqualTo(Status.Code.UNAUTHENTICATED));
        } finally {
          channel.shutdownNow();
        }
      }
    }
  }
}
