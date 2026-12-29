package ec.gob.sumak.media.application;

import ec.gob.sumak.media.application.port.Caller;
import ec.gob.sumak.media.application.port.InstitutionalRole;
import ec.gob.sumak.media.application.port.RoleGrant;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

final class Fixtures {
  static final String LIMITS =
      "INCIDENT:image/jpeg=5242880,WORK:image/png=10485760,REPORT:application/pdf=26214400,"
          + "REPORT:audio/mpeg=52428800";
  static final Instant NOW = Instant.parse("2026-12-28T10:00:00Z");
  static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  static final String SHA = "a".repeat(64);

  private Fixtures() {}

  static Caller caller(InstitutionalRole role) {
    return new Caller(UUID.randomUUID(), List.of(new RoleGrant(role, "GLOBAL")));
  }

  static Caller citizen() {
    return caller(InstitutionalRole.CITIZEN);
  }

  /**
   * The validation worker authenticates with a super administrator grant until a machine role
   * exists.
   */
  static Caller processor() {
    return caller(InstitutionalRole.SUPER_ADMINISTRATOR);
  }

  static Caller incidentOperator() {
    return caller(InstitutionalRole.INCIDENTS_AND_COMPLAINTS_OPERATOR);
  }
}
