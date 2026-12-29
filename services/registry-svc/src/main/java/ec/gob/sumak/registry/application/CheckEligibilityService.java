package ec.gob.sumak.registry.application;

import ec.gob.sumak.registry.application.port.HmacKeyProvider;
import ec.gob.sumak.registry.application.port.HmacKeyUnavailableException;
import ec.gob.sumak.registry.application.port.IdempotencyEntry;
import ec.gob.sumak.registry.application.port.IdempotencyStore;
import ec.gob.sumak.registry.application.port.RegistryRecordRepository;
import ec.gob.sumak.registry.application.port.RegistryStoreException;
import ec.gob.sumak.registry.application.port.UnitOfWork;
import ec.gob.sumak.registry.application.port.ValidationRepository;
import ec.gob.sumak.registry.domain.EligibilityDecision;
import ec.gob.sumak.registry.domain.NormalizedDocument;
import ec.gob.sumak.registry.domain.RegistryRecord;
import ec.gob.sumak.registry.domain.RegistryValidation;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of the eligibility check (ADR-0025). It fails closed: ALLOW needs an active record
 * in the latest active batch, valid today, and a proof of ownership; no record or no proof is DENY;
 * an unavailable roll, key custody or store is PENDING, never ALLOW. The document is normalized and
 * only its keyed hash is used afterwards: it is never logged or stored. Idempotent by request key:
 * the same key and content replays the stored answer, other content is a conflict.
 */
public final class CheckEligibilityService {
  static final String OPERATION = "CheckEligibility";
  private static final String SCOPE = "registry-eligibility";
  private static final Logger LOG = LoggerFactory.getLogger(CheckEligibilityService.class);

  private final RegistryRecordRepository records;
  private final ValidationRepository validations;
  private final IdempotencyStore idempotency;
  private final HmacKeyProvider keys;
  private final UnitOfWork unitOfWork;
  private final Clock clock;
  private final Duration validity;

  public CheckEligibilityService(
      RegistryRecordRepository records,
      ValidationRepository validations,
      IdempotencyStore idempotency,
      HmacKeyProvider keys,
      UnitOfWork unitOfWork,
      Clock clock,
      Duration validity) {
    this.records = records;
    this.validations = validations;
    this.idempotency = idempotency;
    this.keys = keys;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
    this.validity = validity;
  }

  public EligibilityResult check(CheckEligibilityCommand command) {
    var document = NormalizedDocument.of(command.document());
    String hmac;
    try {
      hmac = keys.documentHmac(document.value());
    } catch (HmacKeyUnavailableException unavailable) {
      return failClosed(command, "KEY_CUSTODY_UNAVAILABLE");
    }
    var digest = digest(command, hmac);
    try {
      var prior = idempotency.find(SCOPE, OPERATION, command.requestKey());
      if (prior.isPresent()) {
        return replay(prior.get(), digest, command);
      }
      if (hasProof(command) && isNil(command.ruleRef())) {
        return rejectRule(command);
      }
      var record = records.findLatestByDocumentHmac(hmac);
      var validation = decide(command, record);
      return unitOfWork.execute(() -> persist(command, digest, validation));
    } catch (RegistryStoreException failure) {
      LOG.atError()
          .addKeyValue("operation", "check_eligibility")
          .addKeyValue("error_code", "REGISTRY_STORE_UNAVAILABLE")
          .log("registry store failed; answering PENDING for request {}", command.requestKey());
      return pending();
    }
  }

  private static boolean hasProof(CheckEligibilityCommand command) {
    return command.proofRef() != null && !command.proofRef().isBlank();
  }

  private static boolean isNil(UUID ruleRef) {
    return ruleRef.getMostSignificantBits() == 0L && ruleRef.getLeastSignificantBits() == 0L;
  }

  /** An invalid rule reference is DENY and stores nothing: rule_ref is NOT NULL in the table. */
  private EligibilityResult rejectRule(CheckEligibilityCommand command) {
    LOG.atWarn()
        .addKeyValue("operation", "check_eligibility")
        .addKeyValue("error_code", "RULE_REF_INVALID")
        .log("rule_ref rejected, answering DENY for request {}", command.requestKey());
    return new EligibilityResult(EligibilityDecision.DENY, Optional.empty(), Optional.empty());
  }

  private RegistryValidation decide(
      CheckEligibilityCommand command, Optional<RegistryRecord> found) {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var today = now.atZone(ZoneOffset.UTC).toLocalDate();
    var proof =
        command.proofRef() == null || command.proofRef().isBlank() ? null : command.proofRef();
    var id = UUID.randomUUID();
    if (found.isEmpty() || !found.get().isEligibleOn(today) || proof == null) {
      var registryId = found.map(RegistryRecord::id).orElse(null);
      return RegistryValidation.deny(
          id, registryId, command.requestKey(), command.purpose(), command.ruleRef(), proof, now);
    }
    return RegistryValidation.allow(
        id,
        found.get().id(),
        command.requestKey(),
        command.purpose(),
        command.ruleRef(),
        proof,
        now,
        now.plus(validity));
  }

  private EligibilityResult persist(
      CheckEligibilityCommand command, String digest, RegistryValidation validation) {
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, command.requestKey(), digest, validation.id()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.requestKey())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command);
    }
    validations.add(validation);
    LOG.atInfo()
        .addKeyValue("operation", "check_eligibility")
        .log(
            "eligibility {} stored as {} for {}",
            validation.decision(),
            validation.id(),
            validation.purpose());
    return result(validation);
  }

  private EligibilityResult replay(
      IdempotencyEntry entry, String digest, CheckEligibilityCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "check_eligibility")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("request key {} reused with different content", command.requestKey());
      throw new IdempotencyConflictException();
    }
    var stored =
        validations.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "check_eligibility")
        .log("request {} replayed as {}", command.requestKey(), stored.id());
    return result(stored);
  }

  private EligibilityResult failClosed(CheckEligibilityCommand command, String reason) {
    LOG.atError()
        .addKeyValue("operation", "check_eligibility")
        .addKeyValue("error_code", reason)
        .log("answering PENDING for request {}", command.requestKey());
    return pending();
  }

  private static EligibilityResult pending() {
    return new EligibilityResult(EligibilityDecision.PENDING, Optional.empty(), Optional.empty());
  }

  private static EligibilityResult result(RegistryValidation validation) {
    return new EligibilityResult(
        validation.decision(), Optional.of(validation.id()), validation.expiresAt());
  }

  /** The document enters only through its HMAC; proof and rule are part of the content. */
  private static String digest(CheckEligibilityCommand command, String hmac) {
    var proof = command.proofRef() == null ? "" : command.proofRef();
    return Digests.of(command.purpose() + "|" + command.ruleRef() + "|" + proof + "|" + hmac);
  }
}
