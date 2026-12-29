package ec.gob.sumak.registry.adapter.out;

import java.util.Objects;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;
import software.amazon.awssdk.services.secretsmanager.model.GetSecretValueRequest;

/** AWS Secrets Manager source: the only class that touches the SDK request model. */
final class AwsSecretSource implements SecretSource {
  private final SecretsManagerClient client;
  private final String secretId;

  AwsSecretSource(SecretsManagerClient client, String secretId) {
    this.client = Objects.requireNonNull(client, "client");
    this.secretId = requireSecretId(secretId);
  }

  static String requireSecretId(String secretId) {
    if (secretId == null || secretId.isBlank()) {
      throw new IllegalArgumentException("secret id must not be blank");
    }
    return secretId.strip();
  }

  @Override
  public String fetch() {
    return client
        .getSecretValue(GetSecretValueRequest.builder().secretId(secretId).build())
        .secretString();
  }
}
