# Identity rule-to-test traceability (SCRUM-74)

Unit scope: domain and application, without database. Test names are relative to
`src/test/java/ec/gob/sumak/identity`; `app` is `application`. "README" means the
behavior is a choice recorded in [README.md](README.md), some pending review. A row
is not requirement acceptance.

| Rule | Source | Accepted | Rejected, duplicate or conflict |
|---|---|---|---|
| Account invariants, opaque id, `(issuer, subject)` identity | RF-AUTH-18; `identity_account` | `domain/IdentityAccountTest`, `domain/OidcIdentityTest` | same classes |
| Transitions: `PENDING` to `ACTIVE`, `ACTIVE` to `SUSPENDED` and back | RF-AUTH-14; README "Account status" | `domain/IdentityAccountStatusTransitionTest`, `app/SetInstitutionalUserStatusServiceTest` | all other transitions and `PENDING` requests: same classes, `app/SetInstitutionalUserStatusCommandTest` |
| Suspension withholds roles; reactivation restores only those still valid | RF-AUTH-14, 17; README | `domain/IdentityAccountReactivationTest`, `app/IdentityCommandTransitionTest#reactivationReturnsTheRetainedRolesAndAnnouncesNoFact` | `domain/IdentityAccountReactivationTest#reactivationDoesNotReviveExpiredOrRevokedRoles`, `app/IdentityCommandTransitionTest#replayedReactivationDoesNotUndoALaterSuspension` |
| Only an active Super Administrator administers accounts | RF-AUTH-14, 15 | `app/SetInstitutionalUserStatusServiceTest` | `security/AuthorizationDenialTest`, `security/InstitutionalAccessDenialTest`, `security/SubjectLinkDenialTest` |
| Role assignment: validity window, scope, no duplicate active grant | RF-AUTH-12, 15; `role_assignment` | `domain/RoleAssignmentTest`, `domain/IdentityAccountTest`, `domain/InstitutionalScopeTest` | same classes |
| Revocation: not before start, first timestamp kept, only owned grant; re-grant allowed | `role_assignment` | `domain/IdentityAccountRevocationTest`, `domain/RoleRevocationAuthorizationTest` | same classes |
| Role replacement is one version step; empty list revokes all | RF-AUTH-14; `assignInstitutionalRoles`; README | `domain/IdentityAccountRoleReplacementTest`, `app/AssignInstitutionalRolesServiceTest` | same classes (duplicates, ended periods, stale version) |
| Channel: no `CITIZEN` role for staff; roles require an active staff account | RF-AUTH-13 (partial) | `domain/IdentityAccountRoleReplacementTest` | same, `domain/StaffSubjectProofTest`, `app/AssignInstitutionalRolesServiceTest`, `app/LinkInstitutionalUserServiceTest` |
| Linking creates a pending staff account; role inert until activation | RF-AUTH-18; `identity_person_link` | `app/LinkInstitutionalUserServiceTest`, `domain/IdentityAccountReactivationTest#linkedInitialRoleIsRecordedButGrantsNothingUntilActivation` | unproven subject, bad input: `app/LinkInstitutionalUserServiceTest`, `domain/StaffSubjectProofTest` |
| One link per identity and directory reference, in every status | `identity_person_link`; README | `app/IdentityCommandTransitionTest#sameSubjectFromAnotherIssuerIsADistinctLink` | `app/IdentityCommandTransitionTest#linkedIdentityStaysLinkedWhateverTheAccountStatus`, `app/LinkInstitutionalUserServiceTest` |
| Idempotency per actor and operation; rejected command records no key | `idempotency_record`; README | `app/LinkInstitutionalUserIdempotencyTest`, `app/port/IdempotencyKeyTest`, `app/IdentityCommandTransitionTest#rejected*DoesNotConsumeItsKey`, `#unprovenLinkCanBeRetriedWithTheSameKeyOnceProvisioned` | different payload: the three service tests and `app/LinkInstitutionalUserIdempotencyTest` |
| Optimistic concurrency: one version per change, no blind retry | `row_version` | `domain/IdentityAccountOptimisticConcurrencyTest` | `app/OptimisticConcurrencyNoBlindRetryTest` |
| Suspension and role change end provider sessions after commit; replay repeats it | RF-AUTH-17; README "Session revocation" | the two command service tests, `app/IdentityCommandTransitionTest#replayed*` | `security/RevocationDenialTest`; rejected, conflicting or reactivation commands end none |
| Only active accounts authenticate; own identity and listing reads | RF-AUTH-15, 18 | `app/AuthenticateCallerServiceTest`, `app/MyAdminIdentityServiceTest`, `app/ListInstitutionalUsersServiceTest` | same classes, `security/InstitutionalAccessDenialTest` |
| Outbox delivery retries without losing events | README "Outbox events and relay" | `app/OutboxRelayServiceTest` | same class |
| Staff directory proof is read-only and fails closed (disabled, unknown, no approved group, non-federated subject, directory error); approved groups and LDAP settings are validated | RF-AUTH-18; SCRUM-205 | `infrastructure/directory/LdapStaffDirectoryTest`, `ApprovedGroupRolesTest`, `LdapDirectorySettingsTest` | `infrastructure/directory/JndiLdapLookupIT` (OpenLDAP Testcontainer with `infra/local/ldap/seed.ldif`; skipped without Docker) |

PostgreSQL enforcement of these rules belongs to the `*IT` classes
(`integrationTest`).

## Not covered because not implemented or not approved

- RF-AUTH-13: the token client channel is not checked, and
  `setInstitutionalUserStatus` does not check the target account channel.
- `IdentityAccount.assign` (no production caller) accepts `CITIZEN` on a staff
  account and does not detect duplicates among not yet started grants.
- No incompatible-role policy; the last Super Administrator can be removed or
  suspended.
- RF-AUTH-16 (votes and electoral roll) has no operation in this service.
- RF-AUTH-17 inactivity period is a provider setting.
