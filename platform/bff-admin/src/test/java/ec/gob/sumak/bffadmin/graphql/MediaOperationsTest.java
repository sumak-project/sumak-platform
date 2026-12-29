package ec.gob.sumak.bffadmin.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.bffadmin.support.JsonLogCapture;
import ec.gob.sumak.bffadmin.support.LocalIssuer;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadRequest;
import ec.gob.sumak.contracts.media.v1.ConfirmMediaUploadResponse;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentRequest;
import ec.gob.sumak.contracts.media.v1.CreateUploadIntentResponse;
import ec.gob.sumak.contracts.media.v1.RefreshUploadIntentRequest;
import io.grpc.Status;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.annotation.DirtiesContext;

/** Citizen media upload operations: caller token forwarded, idempotency, validation, privacy. */
// A fresh context per test keeps the circuit breaker of one test out of the next.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class MediaOperationsTest extends ComponentTest {
  private static final String CITIZEN = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa";
  private static final String MEDIA_ID = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  private static final String INTENT_ID = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  private static final String SHA = "a".repeat(64);
  private static final String TARGET = "https://storage.synthetic.example/secret-target-marker";
  private static final String HEADER_VALUE = "secret-header-value-marker";
  private static final String CREATE =
      "mutation($input: CreateUploadIntentInput!) { createUploadIntent(input: $input) "
          + "{ mediaId intentId uploadTarget expiresAt headers { name value } } }";
  private static final String CONFIRM =
      "mutation($input: ConfirmMediaUploadInput!) "
          + "{ confirmMediaUpload(input: $input) { mediaId status reasonCode } }";
  private static final String REFRESH =
      "mutation($id: ID!) { refreshUploadIntent(intentId: $id) "
          + "{ mediaId intentId uploadTarget expiresAt headers { name value } } }";

  private String citizen() {
    return ISSUER.sign(LocalIssuer.accessClaims().subject(CITIZEN));
  }

  private static Map<String, Object> create(Map<String, Object> overrides) {
    var input = new HashMap<String, Object>();
    input.put("resourceKind", "INCIDENT");
    input.put("contentType", "image/jpeg");
    input.put("sizeBytes", 1024);
    input.put("sha256", SHA);
    input.put("commandId", Operations.COMMAND);
    input.putAll(overrides);
    return Map.of("input", input);
  }

  private static Map<String, Object> confirm(Map<String, Object> overrides) {
    var input = new HashMap<String, Object>();
    input.put("intentId", INTENT_ID);
    input.put("sha256", SHA);
    input.put("commandId", Operations.COMMAND);
    input.putAll(overrides);
    return Map.of("input", input);
  }

  private static CreateUploadIntentResponse intent() {
    return CreateUploadIntentResponse.newBuilder()
        .setMediaId(MEDIA_ID)
        .setIntentId(INTENT_ID)
        .setUploadTarget(TARGET)
        .setExpiresAt(Timestamp.newBuilder().setSeconds(1_767_225_600L))
        .putHeaders("x-amz-checksum-sha256", HEADER_VALUE)
        .build();
  }

  @Test
  void createForwardsTheCallerTokenAndNeverLogsTheTarget() {
    MEDIA.respond(intent());
    String token = citizen();

    try (var logs = new JsonLogCapture()) {
      var response = client.post(token, CREATE, create(Map.of()));

      assertThat(response.errors()).isEmpty();
      assertThat(response.data().get("createUploadIntent").toString())
          .contains(MEDIA_ID, INTENT_ID, TARGET, "2026-01-01T00:00:00Z", HEADER_VALUE);
      assertThat(logs.output())
          .doesNotContain(TARGET, "secret-target-marker", HEADER_VALUE, SHA, token);
    }
    var call = MEDIA.calls().get(0);
    assertThat(call.authorization()).isEqualTo("Bearer " + token);
    var request = (CreateUploadIntentRequest) call.request();
    assertThat(request.getResourceKind()).isEqualTo("INCIDENT");
    assertThat(request.getContentType()).isEqualTo("image/jpeg");
    assertThat(request.getSizeBytes()).isEqualTo(1024);
    assertThat(request.getSha256()).isEqualTo(SHA);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);
  }

  @Test
  void confirmAndRefreshReachTheBackend() {
    MEDIA.respond(
        ConfirmMediaUploadResponse.newBuilder()
            .setMediaId(MEDIA_ID)
            .setStatus("REJECTED")
            .setReasonCode("CHECKSUM_MISMATCH")
            .setVersion(2)
            .build());
    var confirmed = client.post(citizen(), CONFIRM, confirm(Map.of()));
    assertThat(confirmed.errors()).isEmpty();
    assertThat(confirmed.data().get("confirmMediaUpload").toString())
        .contains(MEDIA_ID, "REJECTED", "CHECKSUM_MISMATCH");
    var request = (ConfirmMediaUploadRequest) MEDIA.calls().get(0).request();
    assertThat(request.getIntentId()).isEqualTo(INTENT_ID);
    assertThat(request.getCommandId()).isEqualTo(Operations.COMMAND);

    MEDIA.reset();
    MEDIA.respond(intent());
    var refreshed = client.post(citizen(), REFRESH, Map.of("id", INTENT_ID));
    assertThat(refreshed.errors()).isEmpty();
    assertThat(refreshed.data().get("refreshUploadIntent").toString()).contains(INTENT_ID);
    assertThat(((RefreshUploadIntentRequest) MEDIA.calls().get(0).request()).getIntentId())
        .isEqualTo(INTENT_ID);
  }

  @ParameterizedTest
  @ValueSource(strings = {CREATE, CONFIRM, REFRESH})
  void anonymousCallersNeverReachTheBackend(String document) {
    Map<String, Object> variables =
        document.equals(CREATE)
            ? create(Map.of())
            : document.equals(CONFIRM) ? confirm(Map.of()) : Map.of("id", INTENT_ID);

    var response = client.post(null, document, variables);

    assertThat(response.errors().toString()).contains("UNAUTHENTICATED");
    assertThat(MEDIA.calls()).isEmpty();
  }

  @Test
  void invalidCreateInputNeverReachesTheBackend() {
    for (var variables :
        List.of(
            create(Map.of("sha256", "A".repeat(64))),
            create(Map.of("sha256", "a".repeat(63))),
            create(Map.of("sha256", "g".repeat(64))),
            create(Map.of("sizeBytes", 0)),
            create(Map.of("sizeBytes", -1)),
            create(Map.of("sizeBytes", 5_242_881)),
            create(Map.of("contentType", "image/gif")),
            create(Map.of("contentType", "application/pdf")),
            create(Map.of("commandId", "not-a-uuid")))) {
      assertThat(client.post(citizen(), CREATE, variables).errors().toString())
          .contains("VALIDATION_FAILED");
    }
    assertThat(MEDIA.calls()).isEmpty();
  }

  @Test
  void invalidConfirmAndRefreshInputNeverReachTheBackend() {
    for (var response :
        List.of(
            client.post(citizen(), CONFIRM, confirm(Map.of("sha256", "xyz"))),
            client.post(citizen(), CONFIRM, confirm(Map.of("intentId", "not-a-uuid"))),
            client.post(citizen(), CONFIRM, confirm(Map.of("commandId", "not-a-uuid"))),
            client.post(citizen(), REFRESH, Map.of("id", "not-a-uuid")))) {
      assertThat(response.errors().toString()).contains("VALIDATION_FAILED");
    }
    assertThat(MEDIA.calls()).isEmpty();
  }

  @Test
  void onlyIncidentEvidenceCanBeRequestedByCitizens() {
    var response = client.post(citizen(), CREATE, create(Map.of("resourceKind", "WORK")));

    assertThat(response.errors()).isNotEmpty();
    assertThat(MEDIA.calls()).isEmpty();
  }

  @Test
  void aRefusedUploadIsNotRetriedAndHidesBackendDetail() {
    MEDIA.fail(Status.INVALID_ARGUMENT.withDescription("secret-backend-detail"));

    var response = client.post(citizen(), CREATE, create(Map.of()));

    assertThat(response.errors().toString())
        .contains("VALIDATION_FAILED")
        .doesNotContain("secret-backend-detail");
    assertThat(MEDIA.calls()).hasSize(1);
  }

  @Test
  void anUnavailableCreateIsRetriedOnceWithTheSameCommandId() {
    MEDIA.fail(Status.UNAVAILABLE);

    var response = client.post(citizen(), CREATE, create(Map.of()));

    assertThat(response.errors().toString()).contains("UNAVAILABLE");
    assertThat(MEDIA.calls()).hasSize(2);
    assertThat(MEDIA.calls())
        .extracting(call -> ((CreateUploadIntentRequest) call.request()).getCommandId())
        .containsOnly(Operations.COMMAND);
  }
}
