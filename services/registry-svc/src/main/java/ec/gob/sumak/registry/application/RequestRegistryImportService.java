package ec.gob.sumak.registry.application;

import ec.gob.sumak.registry.application.port.BatchRepository;
import ec.gob.sumak.registry.application.port.IdempotencyEntry;
import ec.gob.sumak.registry.application.port.IdempotencyStore;
import ec.gob.sumak.registry.application.port.UnitOfWork;
import ec.gob.sumak.registry.domain.RegistryImportBatch;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Command side of the import ingress (ADR-0025 decision 2). It only records a RECEIVED batch for a
 * file already stored in media-svc: it does not read the file, publish work or touch records.
 * Idempotent by command id: the same id and content returns the same batch, other content is a
 * conflict. Source system and external key are fixed by the ingress (the command id is the key)
 * until the request carries them; the effective date is the day of reception.
 */
public final class RequestRegistryImportService {
  static final String OPERATION = "RequestRegistryImport";
  static final String SOURCE_SYSTEM = "registry-import-ingress";
  private static final String SCOPE = "registry-import";
  private static final Logger LOG = LoggerFactory.getLogger(RequestRegistryImportService.class);

  private final BatchRepository batches;
  private final IdempotencyStore idempotency;
  private final UnitOfWork unitOfWork;
  private final Clock clock;

  public RequestRegistryImportService(
      BatchRepository batches, IdempotencyStore idempotency, UnitOfWork unitOfWork, Clock clock) {
    this.batches = batches;
    this.idempotency = idempotency;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  public ImportReceipt request(RequestRegistryImportCommand command) {
    var digest = Digests.of(command.mediaRef() + "|" + command.digest());
    var prior = idempotency.find(SCOPE, OPERATION, command.commandId());
    if (prior.isPresent()) {
      return replay(prior.get(), digest, command);
    }
    return unitOfWork.execute(() -> create(command, digest));
  }

  private ImportReceipt create(RequestRegistryImportCommand command, String digest) {
    var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    var batch =
        RegistryImportBatch.receive(
            UUID.randomUUID(),
            SOURCE_SYSTEM,
            command.commandId().toString(),
            command.mediaRef(),
            command.digest(),
            now.atZone(ZoneOffset.UTC).toLocalDate(),
            now);
    var registered =
        idempotency.register(
            new IdempotencyEntry(SCOPE, OPERATION, command.commandId(), digest, batch.id()));
    if (!registered) {
      var winner =
          idempotency
              .find(SCOPE, OPERATION, command.commandId())
              .orElseThrow(IdempotencyConflictException::new);
      return replay(winner, digest, command);
    }
    batches.add(batch);
    LOG.atInfo()
        .addKeyValue("operation", "request_registry_import")
        .log("import batch {} received for command {}", batch.id(), command.commandId());
    return new ImportReceipt(batch.id(), batch.status());
  }

  private ImportReceipt replay(
      IdempotencyEntry entry, String digest, RequestRegistryImportCommand command) {
    if (!entry.requestDigest().equals(digest)) {
      LOG.atWarn()
          .addKeyValue("operation", "request_registry_import")
          .addKeyValue("error_code", "IDEMPOTENCY_CONFLICT")
          .log("command {} reused with different content", command.commandId());
      throw new IdempotencyConflictException();
    }
    var stored =
        batches.findById(entry.resourceRef()).orElseThrow(IdempotencyConflictException::new);
    LOG.atInfo()
        .addKeyValue("operation", "request_registry_import")
        .log("command {} replayed as batch {}", command.commandId(), stored.id());
    return new ImportReceipt(stored.id(), stored.status());
  }
}
