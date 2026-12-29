package ec.gob.sumak.registry.application;

import ec.gob.sumak.registry.domain.BatchStatus;
import java.util.UUID;

/** Outcome of an import request: the batch and its current status. */
public record ImportReceipt(UUID batchId, BatchStatus status) {}
