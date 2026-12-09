package ec.gob.sumak.citizen.adapter.out;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ConsentStore;
import ec.gob.sumak.citizen.application.port.IdempotencyStore;
import ec.gob.sumak.citizen.application.port.ProcessedEventStore;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
import ec.gob.sumak.citizen.domain.ConsentDecision;
import ec.gob.sumak.citizen.domain.ProfileStatus;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * PostgreSQL adapter over the service's own database. Parameterized SQL only; technical failures
 * surface as {@link ProfileStoreException} without SQL text or values.
 */
final class PostgresCitizenStore
    implements CitizenProfileStore, ProcessedEventStore, IdempotencyStore, ConsentStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresCitizenStore.class);
  private static final String COLUMNS =
      "id, account_ref, status, language, parish_ref, identity_version, created_at, updated_at,"
          + " row_version";

  private final JdbcTemplate jdbc;

  PostgresCitizenStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<CitizenProfile> lockByAccountRef(UUID accountRef) {
    return query(
        "SELECT " + COLUMNS + " FROM citizen_profile WHERE account_ref = ? FOR UPDATE", accountRef);
  }

  @Override
  public Optional<CitizenProfile> findByAccountRef(UUID accountRef) {
    return query("SELECT " + COLUMNS + " FROM citizen_profile WHERE account_ref = ?", accountRef);
  }

  private Optional<CitizenProfile> query(String sql, UUID accountRef) {
    try {
      return jdbc
          .query(
              sql,
              (rs, row) ->
                  new CitizenProfile(
                      rs.getObject("id", UUID.class),
                      rs.getObject("account_ref", UUID.class),
                      ProfileStatus.valueOf(rs.getString("status")),
                      rs.getString("language"),
                      rs.getObject("parish_ref", UUID.class),
                      rs.getLong("identity_version"),
                      rs.getTimestamp("created_at").toInstant(),
                      rs.getTimestamp("updated_at").toInstant(),
                      rs.getLong("row_version")),
              accountRef)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("profile read", failure);
    }
  }

  @Override
  public void insert(CitizenProfile profile) {
    try {
      jdbc.update(
          "INSERT INTO citizen_profile (id, account_ref, status, language, parish_ref,"
              + " identity_version, created_at, updated_at, row_version)"
              + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
          profile.id(),
          profile.accountRef(),
          profile.status().name(),
          profile.language(),
          profile.parishRef(),
          profile.identityVersion(),
          Timestamp.from(profile.createdAt()),
          Timestamp.from(profile.updatedAt()),
          profile.rowVersion());
    } catch (DuplicateKeyException concurrent) {
      // Another delivery created the profile of this account first.
      LOG.atWarn()
          .addKeyValue("operation", "profile_insert")
          .addKeyValue("error_code", "CONCURRENT_INSERT")
          .log("Profile insert lost a race on the account reference");
      throw new StaleProfileException();
    } catch (DataAccessException failure) {
      throw storeFailure("profile insert", failure);
    }
    LOG.atDebug().addKeyValue("operation", "profile_insert").log("Profile row inserted");
  }

  @Override
  public void update(CitizenProfile next, long expectedRowVersion) {
    int rows;
    try {
      rows =
          jdbc.update(
              "UPDATE citizen_profile SET status = ?, language = ?, parish_ref = ?,"
                  + " identity_version = ?, updated_at = ?, row_version = ?"
                  + " WHERE id = ? AND row_version = ?",
              next.status().name(),
              next.language(),
              next.parishRef(),
              next.identityVersion(),
              Timestamp.from(next.updatedAt()),
              next.rowVersion(),
              next.id(),
              expectedRowVersion);
    } catch (DataAccessException failure) {
      throw storeFailure("profile update", failure);
    }
    if (rows != 1) {
      LOG.atWarn()
          .addKeyValue("operation", "profile_update")
          .addKeyValue("error_code", "STALE_ROW_VERSION")
          .log("Profile update lost an optimistic race");
      throw new StaleProfileException();
    }
  }

  @Override
  public Optional<String> digestOf(UUID eventId) {
    try {
      return jdbc
          .query(
              "SELECT digest FROM processed_event WHERE event_id = ?",
              (rs, row) -> rs.getString(1),
              eventId)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("inbox read", failure);
    }
  }

  @Override
  public boolean register(
      UUID eventId, String eventType, String digest, UUID accountRef, long aggregateVersion) {
    try {
      return jdbc.update(
              "INSERT INTO processed_event (event_id, event_type, digest, account_ref,"
                  + " aggregate_version, received_at) VALUES (?, ?, ?, ?, ?, ?)"
                  + " ON CONFLICT (event_id) DO NOTHING",
              eventId,
              eventType,
              digest,
              accountRef,
              aggregateVersion,
              Timestamp.from(Instant.now()))
          == 1;
    } catch (DataAccessException failure) {
      throw storeFailure("inbox insert", failure);
    }
  }

  @Override
  public Optional<Entry> find(UUID commandId, UUID accountRef, String operation) {
    try {
      return jdbc
          .query(
              "SELECT request_digest, resource_ref, result_version, changed FROM idempotency_record"
                  + " WHERE scope_key = ? AND operation = ? AND command_id = ?",
              (rs, row) ->
                  new Entry(
                      rs.getString(1),
                      rs.getObject(2, UUID.class),
                      rs.getLong(3),
                      rs.getBoolean(4)),
              accountRef.toString(),
              operation,
              commandId)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("idempotency read", failure);
    }
  }

  @Override
  public void register(
      UUID commandId,
      UUID accountRef,
      String operation,
      String requestDigest,
      UUID resourceRef,
      long resultVersion,
      boolean changed) {
    try {
      jdbc.update(
          "INSERT INTO idempotency_record (scope_key, operation, command_id, request_digest,"
              + " resource_ref, result_version, changed, created_at)"
              + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          accountRef.toString(),
          operation,
          commandId,
          requestDigest,
          resourceRef,
          resultVersion,
          changed,
          Timestamp.from(Instant.now()));
    } catch (DataAccessException failure) {
      throw storeFailure("idempotency insert", failure);
    }
  }

  @Override
  public Optional<ConsentDecision> latest(UUID citizenId, String purpose) {
    try {
      return jdbc
          .query(
              "SELECT id, citizen_id, purpose, policy_version, granted, decided_at, channel"
                  + " FROM citizen_consent WHERE citizen_id = ? AND purpose = ?"
                  + " ORDER BY decided_at DESC, id DESC LIMIT 1",
              (rs, row) ->
                  new ConsentDecision(
                      rs.getObject("id", UUID.class),
                      rs.getObject("citizen_id", UUID.class),
                      rs.getString("purpose"),
                      rs.getString("policy_version"),
                      rs.getBoolean("granted"),
                      rs.getTimestamp("decided_at").toInstant(),
                      rs.getString("channel")),
              citizenId,
              purpose)
          .stream()
          .findFirst();
    } catch (DataAccessException failure) {
      throw storeFailure("consent read", failure);
    }
  }

  @Override
  public void append(ConsentDecision decision) {
    try {
      jdbc.update(
          "INSERT INTO citizen_consent (id, citizen_id, purpose, policy_version, granted,"
              + " decided_at, channel) VALUES (?, ?, ?, ?, ?, ?, ?)",
          decision.id(),
          decision.citizenId(),
          decision.purpose(),
          decision.policyVersion(),
          decision.granted(),
          Timestamp.from(decision.decidedAt()),
          decision.channel());
    } catch (DataAccessException failure) {
      throw storeFailure("consent insert", failure);
    }
  }

  private static ProfileStoreException storeFailure(String what, DataAccessException failure) {
    LOG.atError()
        .addKeyValue("operation", "postgres_store")
        .addKeyValue("error_code", "STORE_FAILURE")
        .log("{} failed: {}", what, failure.getClass().getSimpleName());
    return new ProfileStoreException(what + " failed", failure);
  }
}
