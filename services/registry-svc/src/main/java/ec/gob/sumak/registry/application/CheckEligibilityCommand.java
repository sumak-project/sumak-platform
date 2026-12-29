package ec.gob.sumak.registry.application;

import ec.gob.sumak.registry.domain.Purpose;
import java.util.Objects;
import java.util.UUID;

/** Input of one check. {@code toString} never exposes the document. */
public record CheckEligibilityCommand(
    String document, Purpose purpose, UUID ruleRef, String proofRef, UUID requestKey) {
  public CheckEligibilityCommand {
    Objects.requireNonNull(document, "document");
    Objects.requireNonNull(purpose, "purpose");
    Objects.requireNonNull(ruleRef, "ruleRef");
    Objects.requireNonNull(requestKey, "requestKey");
  }

  @Override
  public String toString() {
    return "CheckEligibilityCommand[purpose=" + purpose + ", requestKey=" + requestKey + "]";
  }
}
