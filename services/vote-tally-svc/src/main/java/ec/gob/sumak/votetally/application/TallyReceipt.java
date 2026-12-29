package ec.gob.sumak.votetally.application;

import ec.gob.sumak.votetally.domain.TallyStatus;
import java.util.UUID;

/** Outcome of a registration: the run and its current status. */
public record TallyReceipt(UUID tallyRunId, TallyStatus status) {}
