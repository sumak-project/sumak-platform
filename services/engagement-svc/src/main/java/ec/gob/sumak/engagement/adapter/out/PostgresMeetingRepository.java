package ec.gob.sumak.engagement.adapter.out;

import ec.gob.sumak.engagement.application.port.MeetingRepository;
import ec.gob.sumak.engagement.domain.Meeting;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/** {@code meeting} and {@code meeting_acta_block} over {@code sumak_engagement}. */
public final class PostgresMeetingRepository implements MeetingRepository {
  private static final Logger LOG = LoggerFactory.getLogger(PostgresMeetingRepository.class);

  private final JdbcTemplate jdbc;
  private final MeetingRows rows;

  public PostgresMeetingRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
    this.rows = new MeetingRows(jdbc);
  }

  @Override
  public Optional<Meeting> findById(UUID id) {
    return Statements.run(
        LOG, "store_find_meeting", () -> rows.load("WHERE id = ?", id).stream().findFirst());
  }

  /** Runs inside the use case transaction: meeting and acta blocks commit together. */
  @Override
  public void add(Meeting m) {
    Statements.run(
        LOG,
        "store_add_meeting",
        () -> {
          var c = m.content();
          jdbc.update(
              """
              INSERT INTO meeting (id, status, published_at, scheduled_at, created_at, updated_at,
                row_version, tag_es, tag_ki, title_es, title_ki, location_es, location_ki, urgent,
                acta_media_file_id, acta_published_at)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
              """,
              m.id(),
              m.status().name(),
              m.publishedAt().map(Statements::utc).orElse(null),
              Statements.utc(c.scheduledAt()),
              Statements.utc(m.createdAt()),
              Statements.utc(m.updatedAt()),
              m.rowVersion(),
              c.tag().es(),
              c.tag().ki(),
              c.title().es(),
              c.title().ki(),
              c.location().es(),
              c.location().ki(),
              c.urgent(),
              m.acta().flatMap(a -> a.mediaFileId()).orElse(null),
              m.actaPublishedAt().map(Statements::utc).orElse(null));
          insertBlocks(m);
          return null;
        });
    LOG.atDebug().addKeyValue("operation", "store_add_meeting").log("meeting {} added", m.id());
  }

  /**
   * Optimistic update of status, dates, texts and the complete acta block list. The attendance
   * count is not written here. Blocks are replaced only when the meeting row was still at the
   * expected version; otherwise nothing is written.
   */
  @Override
  public boolean update(Meeting m, long expectedRowVersion) {
    return Statements.run(
        LOG,
        "store_update_meeting",
        () -> {
          var c = m.content();
          int changed =
              jdbc.update(
                  """
                  UPDATE meeting
                  SET status = ?, published_at = ?, scheduled_at = ?, updated_at = ?, row_version = ?,
                    tag_es = ?, tag_ki = ?, title_es = ?, title_ki = ?, location_es = ?,
                    location_ki = ?, urgent = ?, acta_media_file_id = ?, acta_published_at = ?
                  WHERE id = ? AND row_version = ?
                  """,
                  m.status().name(),
                  m.publishedAt().map(Statements::utc).orElse(null),
                  Statements.utc(c.scheduledAt()),
                  Statements.utc(m.updatedAt()),
                  m.rowVersion(),
                  c.tag().es(),
                  c.tag().ki(),
                  c.title().es(),
                  c.title().ki(),
                  c.location().es(),
                  c.location().ki(),
                  c.urgent(),
                  m.acta().flatMap(a -> a.mediaFileId()).orElse(null),
                  m.actaPublishedAt().map(Statements::utc).orElse(null),
                  m.id(),
                  expectedRowVersion);
          if (changed == 1) {
            jdbc.update("DELETE FROM meeting_acta_block WHERE meeting_id = ?", m.id());
            insertBlocks(m);
          }
          LOG.atDebug()
              .addKeyValue("operation", "store_update_meeting")
              .log("meeting {} updated={}", m.id(), changed == 1);
          return changed == 1;
        });
  }

  private void insertBlocks(Meeting m) {
    int position = 0;
    for (var block : m.acta().map(a -> a.blocks()).orElse(java.util.List.of())) {
      jdbc.update(
          "INSERT INTO meeting_acta_block (id, meeting_id, position, kind, text_es, text_ki)"
              + " VALUES (?, ?, ?, ?, ?, ?)",
          UUID.randomUUID(),
          m.id(),
          position++,
          block.kind().name(),
          block.text().es(),
          block.text().ki());
    }
  }
}
