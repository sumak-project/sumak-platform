package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.AccountStatus;
import java.util.UUID;

public record InstitutionalUserStatusResult(UUID accountRef, AccountStatus status, long version) {}
