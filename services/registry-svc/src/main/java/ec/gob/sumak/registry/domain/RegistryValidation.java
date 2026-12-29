package ec.gob.sumak.registry.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The minimal, append-only result of one eligibility check. It holds no document, name or birth
 * date. ALLOW needs a registry record and an expiry; DENY and PENDING never expire.
 */
public final class RegistryValidation {
  private final UUID id;
  private final UUID registryId;
  private final UUID requestKey;
  private final Purpose purpose;
  private final UUID ruleRef;
  private final EligibilityDecision decision;
  private final String proofRef;
  private final Instant checkedAt;
  private final Instant expiresAt;

  private RegistryValidation(
      UUID id,
      UUID registryId,
      UUID requestKey,
      Purpose purpose,
      UUID ruleRef,
      EligibilityDecision decision,
      String proofRef,
      Instant checkedAt,
      Instant expiresAt) {
    this.id = Objects.requireNonNull(id, "id");
    this.registryId = registryId;
    this.requestKey = Objects.requireNonNull(requestKey, "requestKey");
    this.purpose = Objects.requireNonNull(purpose, "purpose");
    this.ruleRef = Objects.requireNonNull(ruleRef, "ruleRef");
    this.decision = Objects.requireNonNull(decision, "decision");
    this.proofRef = proofRef == null ? null : Checks.text(proofRef, "proofRef", 160);
    this.checkedAt = Objects.requireNonNull(checkedAt, "checkedAt");
    this.expiresAt = expiresAt;
    if (decision == EligibilityDecision.ALLOW) {
      Objects.requireNonNull(registryId, "registryId");
      Objects.requireNonNull(expiresAt, "expiresAt");
      if (!expiresAt.isAfter(checkedAt)) {
        throw new InvalidRegistryDataException("expiresAt must be after checkedAt");
      }
    }
  }

  @SuppressWarnings("java:S107") // one parameter per stored column
  public static RegistryValidation allow(
      UUID id,
      UUID registryId,
      UUID requestKey,
      Purpose purpose,
      UUID ruleRef,
      String proofRef,
      Instant checkedAt,
      Instant expiresAt) {
    return new RegistryValidation(
        id,
        registryId,
        requestKey,
        purpose,
        ruleRef,
        EligibilityDecision.ALLOW,
        proofRef,
        checkedAt,
        expiresAt);
  }

  /** {@code registryId} is the matching record when there is one (inactive or expired). */
  public static RegistryValidation deny(
      UUID id,
      UUID registryId,
      UUID requestKey,
      Purpose purpose,
      UUID ruleRef,
      String proofRef,
      Instant checkedAt) {
    return new RegistryValidation(
        id,
        registryId,
        requestKey,
        purpose,
        ruleRef,
        EligibilityDecision.DENY,
        proofRef,
        checkedAt,
        null);
  }

  public static RegistryValidation pending(
      UUID id, UUID requestKey, Purpose purpose, UUID ruleRef, String proofRef, Instant checkedAt) {
    return new RegistryValidation(
        id,
        null,
        requestKey,
        purpose,
        ruleRef,
        EligibilityDecision.PENDING,
        proofRef,
        checkedAt,
        null);
  }

  /** Rebuilds a stored row; the same invariants apply. */
  @SuppressWarnings("java:S107") // one parameter per stored column
  public static RegistryValidation restore(
      UUID id,
      UUID registryId,
      UUID requestKey,
      Purpose purpose,
      UUID ruleRef,
      EligibilityDecision decision,
      String proofRef,
      Instant checkedAt,
      Instant expiresAt) {
    return new RegistryValidation(
        id, registryId, requestKey, purpose, ruleRef, decision, proofRef, checkedAt, expiresAt);
  }

  public UUID id() {
    return id;
  }

  public Optional<UUID> registryId() {
    return Optional.ofNullable(registryId);
  }

  public UUID requestKey() {
    return requestKey;
  }

  public Purpose purpose() {
    return purpose;
  }

  public UUID ruleRef() {
    return ruleRef;
  }

  public EligibilityDecision decision() {
    return decision;
  }

  public Optional<String> proofRef() {
    return Optional.ofNullable(proofRef);
  }

  public Instant checkedAt() {
    return checkedAt;
  }

  public Optional<Instant> expiresAt() {
    return Optional.ofNullable(expiresAt);
  }

  @Override
  public String toString() {
    return "RegistryValidation[id=" + id + ", purpose=" + purpose + ", decision=" + decision + "]";
  }
}
