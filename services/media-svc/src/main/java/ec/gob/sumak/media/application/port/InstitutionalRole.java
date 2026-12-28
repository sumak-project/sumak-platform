package ec.gob.sumak.media.application.port;

/**
 * The roles of the Identity contract media-svc acts on. {@code CITIZEN} may only upload evidence of
 * its own incidents; the other roles are institutional.
 */
public enum InstitutionalRole {
  CITIZEN,
  SUPER_ADMINISTRATOR,
  WORKS_AND_FINANCE_ADMINISTRATOR,
  INCIDENTS_AND_COMPLAINTS_OPERATOR,
  SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION
}
