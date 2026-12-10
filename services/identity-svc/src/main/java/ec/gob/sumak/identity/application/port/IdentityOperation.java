package ec.gob.sumak.identity.application.port;

/** Bounded set of observed use cases; safe as a metric label and span attribute. */
public enum IdentityOperation {
  LINK_INSTITUTIONAL_USER,
  ASSIGN_INSTITUTIONAL_ROLES,
  SET_INSTITUTIONAL_USER_STATUS,
  MY_ADMIN_IDENTITY,
  LIST_INSTITUTIONAL_USERS,
  IMPORT_PRE_REGISTERED_STAFF,
  ACTIVATE_STAFF_FIRST_LOGIN
}
