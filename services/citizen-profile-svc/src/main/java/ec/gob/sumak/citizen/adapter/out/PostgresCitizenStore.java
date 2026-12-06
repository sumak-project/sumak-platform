package ec.gob.sumak.citizen.adapter.out;

import ec.gob.sumak.citizen.application.port.CitizenProfileStore;
import ec.gob.sumak.citizen.application.port.ProcessedEventStore;
import ec.gob.sumak.citizen.application.port.ProfileStoreException;
import ec.gob.sumak.citizen.application.port.StaleProfileException;
import ec.gob.sumak.citizen.domain.CitizenProfile;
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
final class PostgresCitizenStore implements CitizenProfileStore, ProcessedEventStore {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresCitizenStore.class);
  private static final String COLUMNS =
      "id, account_ref, status, language, identity_version, created_at, updated_at, row_version";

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
          "INSERT INTO citizen_profile (id, account_ref, status, language, identity_version,"
              + " created_at, updated_at, row_version) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          profile.id(),
          profile.accountRef(),
          profile.status().name(),
          profile.language(),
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
              "UPDATE citizen_profile SET status = ?, identity_version = ?, updated_at = ?,"
                  + " row_version = ? WHERE id = ? AND row_version = ?",
              next.status().name(),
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

  private static ProfileStoreException storeFailure(String what, DataAccessException failure) {
    LOG.atError()
        .addKeyValue("operation", "postgres_store")
        .addKeyValue("error_code", "STORE_FAILURE")
        .log("{} failed: {}", what, failure.getClass().getSimpleName());
    return new ProfileStoreException(what + " failed", failure);
  }
}
