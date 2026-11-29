package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.application.port.CommandReceipt;
import ec.gob.sumak.identity.application.port.CommandReceiptRepository;
import ec.gob.sumak.identity.application.port.IdempotencyKey;
import ec.gob.sumak.identity.application.port.IdentityAccountRepository;
import ec.gob.sumak.identity.application.port.IdentityEventOutbox;
import ec.gob.sumak.identity.application.port.IdentityOperation;
import ec.gob.sumak.identity.application.port.IdentityOperationTelemetry;
import ec.gob.sumak.identity.application.port.IdentityPersonLinkRepository;
import ec.gob.sumak.identity.application.port.IdentitySecurityEventLog;
import ec.gob.sumak.identity.application.port.IdentityTransaction;
import ec.gob.sumak.identity.application.port.InstitutionalUserDirectory;
import ec.gob.sumak.identity.application.port.StaffDirectory;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.IdentityAccount;
import ec.gob.sumak.identity.domain.IdentityChannel;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import ec.gob.sumak.identity.domain.OidcIdentity;
import ec.gob.sumak.identity.domain.RoleAssignment;
import ec.gob.sumak.identity.domain.StaffSubjectProof;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** In-memory ports for the institutional use cases. Synthetic data only. */
public final class InstitutionalFakes {
  public static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

  public final Accounts accounts = new Accounts();
  public final Receipts receipts = new Receipts();
  public final List<Event> events = new ArrayList<>();
  public final List<SecurityEvent> securityEvents = new ArrayList<>();
  public int directoryCalls;
  public final PersonLinks personLinks = new PersonLinks();
  public final Directory staffDirectory = new Directory();
  public IdentityOperationTelemetry telemetry = passThroughTelemetry();

  public static IdentityOperationTelemetry passThroughTelemetry() {
    return new IdentityOperationTelemetry() {
      @Override
      public <T> T observe(IdentityOperation operation, Supplier<T> action) {
        return action.get();
      }
    };
  }

  public LinkInstitutionalUserService linkService() {
    return new LinkInstitutionalUserService(
        accounts,
        personLinks,
        staffDirectory,
        receipts,
        outbox(),
        securityLog(),
        transaction(),
        clock(),
        telemetry);
  }

  public AssignInstitutionalRolesService assignService() {
    return new AssignInstitutionalRolesService(
        accounts, receipts, outbox(), securityLog(), transaction(), clock(), telemetry);
  }

  private IdentityEventOutbox outbox() {
    return (eventId, type, schemaVersion, aggregateRef, aggregateVersion, occurredAt, payload) ->
        events.add(
            new Event(
                eventId,
                type,
                schemaVersion,
                aggregateRef,
                aggregateVersion,
                occurredAt,
                Map.copyOf(payload)));
  }

  private IdentitySecurityEventLog securityLog() {
    return (eventId, accountId, kind, outcome, occurredAt, reasonCode) ->
        securityEvents.add(
            new SecurityEvent(eventId, accountId, kind, outcome, occurredAt, reasonCode));
  }

  public MyAdminIdentityService myAdminIdentityService() {
    return new MyAdminIdentityService(accounts, transaction(), clock(), telemetry);
  }

  public ListInstitutionalUsersService listService() {
    InstitutionalUserDirectory directory =
        (status, role, now, after, limit) -> {
          directoryCalls++;
          // Lowercase UUID text sorts like the unsigned database order.
          return accounts.stored.values().stream()
              .filter(a -> a.channel() == IdentityChannel.STAFF)
              .filter(a -> status == null || a.status() == status)
              .filter(a -> role == null || a.holdsActiveRole(role, now))
              .filter(a -> after == null || a.id().toString().compareTo(after.toString()) > 0)
              .sorted(Comparator.comparing((IdentityAccount a) -> a.id().toString()))
              .limit(limit)
              .toList();
        };
    return new ListInstitutionalUsersService(
        accounts, directory, transaction(), clock(), telemetry);
  }

  private static Clock clock() {
    return Clock.fixed(NOW, ZoneOffset.UTC);
  }

  private static IdentityTransaction transaction() {
    return new IdentityTransaction() {
      @Override
      public <T> T required(Supplier<T> work) {
        return work.get();
      }
    };
  }

  public static RoleAssignment assignment(InstitutionalRole role) {
    return assignment(role, NOW.minusSeconds(3600), null, null);
  }

  public static RoleAssignment assignment(
      InstitutionalRole role, Instant validFrom, Instant validUntil, Instant revokedAt) {
    return new RoleAssignment(
        UUID.randomUUID(),
        role,
        "GLOBAL",
        "GLOBAL",
        validFrom,
        validUntil,
        revokedAt,
        "granter-ref");
  }

  public record Event(
      UUID eventId,
      String type,
      int schemaVersion,
      UUID aggregateRef,
      long aggregateVersion,
      Instant occurredAt,
      Map<String, Object> payload) {}

  public record SecurityEvent(
      UUID eventId,
      UUID accountId,
      String kind,
      String outcome,
      Instant occurredAt,
      String reasonCode) {}

  /** Returns fresh copies so that unsaved mutations never leak into stored state. */
  public static final class Accounts implements IdentityAccountRepository {
    private final Map<UUID, IdentityAccount> stored = new HashMap<>();
    public final List<Long> expectedVersions = new ArrayList<>();

    public UUID add(AccountStatus status, long version, RoleAssignment... assignments) {
      UUID id = UUID.randomUUID();
      put(id, IdentityChannel.STAFF, status, version, List.of(assignments));
      return id;
    }

    public void put(
        UUID id,
        IdentityChannel channel,
        AccountStatus status,
        long version,
        List<RoleAssignment> assignments) {
      stored.put(
          id,
          IdentityAccount.restore(
              id,
              new OidcIdentity("https://issuer.example/oidc", "synthetic-" + id),
              channel,
              status,
              version,
              assignments));
    }

    public IdentityAccount get(UUID id) {
      return stored.get(id);
    }

    @Override
    public Optional<IdentityAccount> findById(UUID id) {
      return Optional.ofNullable(stored.get(id)).map(Accounts::copy);
    }

    private static IdentityAccount copy(IdentityAccount a) {
      return IdentityAccount.restore(
          a.id(), a.oidcIdentity(), a.channel(), a.status(), a.version(), a.assignments());
    }

    @Override
    public Optional<IdentityAccount> findByOidcIdentity(OidcIdentity identity) {
      return stored.values().stream()
          .filter(a -> a.oidcIdentity().equals(identity))
          .findFirst()
          .map(Accounts::copy);
    }

    @Override
    public boolean existsByOidcIdentity(OidcIdentity identity) {
      return stored.values().stream().anyMatch(a -> a.oidcIdentity().equals(identity));
    }

    public int size() {
      return stored.size();
    }

    @Override
    public void save(IdentityAccount account, long expectedVersion) {
      expectedVersions.add(expectedVersion);
      stored.put(account.id(), copy(account));
    }
  }

  public static final class Receipts implements CommandReceiptRepository {
    public final Map<IdempotencyKey, CommandReceipt> results = new HashMap<>();
    public int queries;

    @Override
    public Optional<CommandReceipt> findReceipt(IdempotencyKey key) {
      queries++;
      return Optional.ofNullable(results.get(key));
    }

    @Override
    public void record(IdempotencyKey key, String digest, UUID resourceRef) {
      results.put(key, new CommandReceipt(key, digest, resourceRef));
    }
  }

  public static final class PersonLinks implements IdentityPersonLinkRepository {
    public final Map<UUID, StaffSubjectProof> stored = new HashMap<>();

    @Override
    public boolean existsByStaffDirectoryRef(String staffDirectoryRef) {
      return stored.values().stream()
          .anyMatch(proof -> proof.staffDirectoryRef().equals(staffDirectoryRef));
    }

    @Override
    public void addStaffLink(UUID accountId, StaffSubjectProof proof) {
      stored.put(accountId, proof);
    }
  }

  /** Proves only the identities provisioned by the test. */
  public static final class Directory implements StaffDirectory {
    private final Map<OidcIdentity, StaffSubjectProof> provisioned = new HashMap<>();
    public int calls;

    public StaffSubjectProof provision(String issuer, String subject, String staffDirectoryRef) {
      var proof = new StaffSubjectProof(staffDirectoryRef, "synthetic-proof", "SYNTHETIC", NOW);
      provisioned.put(new OidcIdentity(issuer, subject), proof);
      return proof;
    }

    public void clear() {
      provisioned.clear();
    }

    @Override
    public Optional<StaffSubjectProof> verify(OidcIdentity identity) {
      calls++;
      return Optional.ofNullable(provisioned.get(identity));
    }
  }
}
