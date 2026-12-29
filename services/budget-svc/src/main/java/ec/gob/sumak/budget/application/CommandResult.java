package ec.gob.sumak.budget.application;

import java.util.UUID;

/**
 * Outcome of a command: the created or changed resource, its row version after the command and the
 * budget version number where one applies (0 otherwise).
 */
public record CommandResult(UUID resourceRef, long version, long sequence) {}
