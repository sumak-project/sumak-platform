package ec.gob.sumak.identity.infrastructure.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import ec.gob.sumak.contracts.auth.v1.RegisterCitizenRequest;
import ec.gob.sumak.contracts.auth.v1.RegisterCitizenResponse;
import ec.gob.sumak.identity.application.CitizenRegistration;
import ec.gob.sumak.identity.application.RegisterCitizenService;
import ec.gob.sumak.identity.application.StaffReference;
import ec.gob.sumak.identity.application.port.CitizenProvider;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class CitizenRegistrationGrpcServiceTest {
  @Test
  void refusesReservedAndMalformedRequestsWithoutLeakingSubmittedIdentity() {
    var calls = new AtomicInteger();
    var ref = new StaffReference("synthetic-reference-key-0123456789".getBytes());
    var service =
        new CitizenRegistrationGrpcService(
            new RegisterCitizenService(
                ref,
                ignored -> true,
                ignored -> {
                  calls.incrementAndGet();
                  return true;
                }));
    var result = invoke(service, request("not-a-uuid", "9999999901"));
    assertThat(result).containsExactly(false);
    assertThat(calls).hasValue(0);
    assertThat(
            new CitizenRegistration("id", "9999999901", "A", "B", "a@b.test", "password")
                .toString())
        .doesNotContain("9999999901", "password");
  }

  @Test
  void permitsOnlyTwentyAttemptsPerServiceMinute() {
    var calls = new AtomicInteger();
    var service =
        new CitizenRegistrationGrpcService(
            new RegisterCitizenService(
                new StaffReference("synthetic-reference-key-0123456789".getBytes()),
                ignored -> false,
                (CitizenProvider)
                    ignored -> {
                      calls.incrementAndGet();
                      return true;
                    }));
    var outcomes = new ArrayList<Boolean>();
    for (int i = 0; i < 21; i++) outcomes.addAll(invoke(service, request(uuid(i), "9999999902")));
    assertThat(calls).hasValue(20);
    assertThat(outcomes).hasSize(21);
    assertThat(outcomes.subList(0, 20)).containsOnly(true);
    assertThat(outcomes.get(20)).isFalse();
  }

  private static List<Boolean> invoke(
      CitizenRegistrationGrpcService service, RegisterCitizenRequest request) {
    var values = new ArrayList<Boolean>();
    service.registerCitizen(
        request,
        new StreamObserver<>() {
          @Override
          public void onNext(RegisterCitizenResponse value) {
            values.add(value.getRegistered());
          }

          @Override
          public void onError(Throwable error) {
            throw new AssertionError(error);
          }

          @Override
          public void onCompleted() {}
        });
    return values;
  }

  private static RegisterCitizenRequest request(String command, String number) {
    return RegisterCitizenRequest.newBuilder()
        .setCommandId(command)
        .setCedula(number)
        .setFirstNames("Synthetic")
        .setLastNames("Citizen")
        .setEmail("citizen@example.test")
        .setPassword("StrongPass1!")
        .build();
  }

  private static String uuid(int value) {
    return "31700000-0000-4000-8000-%012d".formatted(value + 1);
  }
}
