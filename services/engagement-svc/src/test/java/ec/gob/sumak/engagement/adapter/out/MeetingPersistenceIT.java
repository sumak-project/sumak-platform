package ec.gob.sumak.engagement.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.engagement.domain.ActaBlock;
import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.Meeting;
import ec.gob.sumak.engagement.domain.MeetingActa;
import ec.gob.sumak.engagement.domain.MeetingContent;
import ec.gob.sumak.engagement.domain.MeetingStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

/** V2 schema, the meeting repository, catalog, attendance and the opt-in seed (needs Docker). */
class MeetingPersistenceIT {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static PostgreSQLContainer<?> postgres;
  private static JdbcTemplate jdbc;
  private static PostgresMeetingRepository repository;
  private static PostgresMeetingCatalog catalog;
  private static PostgresMeetingAttendance attendance;

  @BeforeAll
  static void start() {
    postgres = new PostgreSQLContainer<>("postgres:16.16-alpine");
    postgres.start();
    var ds =
        new DriverManagerDataSource(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    Flyway.configure()
        .dataSource(ds)
        .locations("classpath:db/migration", "classpath:db/seed")
        .load()
        .migrate();
    jdbc = new JdbcTemplate(ds);
    repository = new PostgresMeetingRepository(jdbc);
    catalog = new PostgresMeetingCatalog(jdbc);
    attendance = new PostgresMeetingAttendance(jdbc);
  }

  @AfterAll
  static void stop() {
    postgres.stop();
  }

  private static MeetingContent content(String title, Instant at) {
    return new MeetingContent(
        new LocalizedText("PROXIMA", "Ki"),
        new LocalizedText(title, null),
        new LocalizedText("Casa Comunal", null),
        at,
        true);
  }

  @Test
  void theSeedGivesTheThreeMobileMeetings() {
    var first = catalog.find(UUID.fromString("f4000000-0000-4000-8000-000000000001")).orElseThrow();
    assertThat(first.content().title().es()).isEqualTo("Asamblea del Presupuesto Participativo");
    assertThat(first.content().title().ki()).isNotBlank();
    assertThat(first.content().urgent()).isTrue();
    assertThat(first.status()).isEqualTo(MeetingStatus.PUBLISHED);
    var third = catalog.find(UUID.fromString("f4000000-0000-4000-8000-000000000003")).orElseThrow();
    assertThat(third.content().urgent()).isFalse();
    assertThat(third.content().tag().es()).isEqualTo("Próxima");
  }

  @Test
  void storesReadsAndUpdatesAMeetingWithItsActaAndOptimisticVersioning() {
    var draft = Meeting.draft(UUID.randomUUID(), content("Titulo", NOW), NOW);
    repository.add(draft);
    var read = repository.findById(draft.id()).orElseThrow();
    assertThat(read.status()).isEqualTo(MeetingStatus.DRAFT);
    assertThat(read.acta()).isEmpty();
    assertThat(read.content().tag().ki()).isEqualTo("Ki");
    assertThat(read.content().scheduledAt()).isEqualTo(NOW);

    var published = read.publish(NOW.plusSeconds(60));
    assertThat(repository.update(published, 99)).isFalse();
    assertThat(repository.update(published, read.rowVersion())).isTrue();

    var file = UUID.randomUUID();
    var acta =
        new MeetingActa(
            List.of(
                new ActaBlock(BlockKind.HEADING, new LocalizedText("Acuerdos", "Ki")),
                new ActaBlock(BlockKind.BULLET, new LocalizedText("Punto", null))),
            file);
    var withActa = published.withActa(acta, NOW.plusSeconds(120)).publishActa(NOW.plusSeconds(180));
    // The two changes made two versions; the stored row is still at the published version.
    assertThat(repository.update(withActa, published.rowVersion())).isTrue();
    var after = repository.findById(draft.id()).orElseThrow();
    assertThat(after.acta().orElseThrow().blocks()).hasSize(2);
    assertThat(after.acta().orElseThrow().mediaFileId()).contains(file);
    assertThat(after.actaPublishedAt()).contains(NOW.plusSeconds(180));
    assertThat(after.publishedAt()).contains(NOW.plusSeconds(60));
  }

  @Test
  void attendanceCountsOncePerCitizenAndDoesNotTouchTheRowVersion() {
    var meeting = Meeting.draft(UUID.randomUUID(), content("Asistencia", NOW), NOW).publish(NOW);
    repository.add(Meeting.draft(meeting.id(), meeting.content(), NOW));
    repository.update(meeting, 1);
    var citizen = UUID.randomUUID();
    assertThat(attendance.confirm(meeting.id(), citizen, NOW)).isTrue();
    assertThat(attendance.confirm(meeting.id(), citizen, NOW)).isFalse();
    assertThat(attendance.confirm(meeting.id(), UUID.randomUUID(), NOW)).isTrue();
    var read = repository.findById(meeting.id()).orElseThrow();
    assertThat(read.attendanceCount()).isEqualTo(2);
    assertThat(read.rowVersion()).isEqualTo(2);
    assertThat(catalog.attendedBy(citizen, List.of(meeting.id(), UUID.randomUUID())))
        .isEqualTo(Set.of(meeting.id()));
    assertThat(catalog.attendedBy(UUID.randomUUID(), List.of(meeting.id()))).isEmpty();
    // A content update keeps the count written by the attendance store.
    var revised = read.revise(content("Otro", NOW), NOW.plusSeconds(5));
    assertThat(repository.update(revised, read.rowVersion())).isTrue();
    assertThat(repository.findById(meeting.id()).orElseThrow().attendanceCount()).isEqualTo(2);
  }

  @Test
  void publishedListPutsUpcomingFirstThenThePastAndPages() {
    var base = Instant.parse("2030-01-01T00:00:00Z");
    var now = base.plusSeconds(1000);
    var past = publish("Pasada", base);
    var soon = publish("Pronto", now.plusSeconds(10));
    var later = publish("Luego", now.plusSeconds(500));
    var ids = List.of(soon, later, past);
    var all = catalog.listPublished(now, 1000, 0).stream().map(Meeting::id).toList();
    var positions = ids.stream().map(all::indexOf).toList();
    assertThat(positions.get(0)).isLessThan(positions.get(1));
    assertThat(positions.get(1)).isLessThan(positions.get(2));
    var firstTwo = catalog.listPublished(now, 2, 0);
    var next = catalog.listPublished(now, 2, 2);
    assertThat(firstTwo).hasSize(2);
    assertThat(next.get(0).id()).isEqualTo(all.get(2));
    assertThat(catalog.list(Optional.of(MeetingStatus.DRAFT), 10, 0))
        .allMatch(m -> m.status() == MeetingStatus.DRAFT);
  }

  private UUID publish(String title, Instant at) {
    var draft = Meeting.draft(UUID.randomUUID(), content(title, at), NOW);
    repository.add(draft);
    repository.update(draft.publish(NOW), 1);
    return draft.id();
  }

  @Test
  void theDatabaseRejectsAPublishedMeetingWithoutDateAndABadBlockKind() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO meeting (id, status, scheduled_at, tag_es, title_es, location_es)"
                        + " VALUES (?, 'PUBLISHED', now(), 't', 'T', 'L')",
                    UUID.randomUUID()))
        .isInstanceOf(DataIntegrityViolationException.class);
    var draft = Meeting.draft(UUID.randomUUID(), content("T", NOW), NOW);
    repository.add(draft);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO meeting_acta_block (id, meeting_id, position, kind, text_es)"
                        + " VALUES (?, ?, 9, 'IMAGE', 'x')",
                    UUID.randomUUID(),
                    draft.id()))
        .isInstanceOf(DataIntegrityViolationException.class);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO meeting_attendance (meeting_id, attendee_ref) VALUES (?, ?)",
                    UUID.randomUUID(),
                    UUID.randomUUID()))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
