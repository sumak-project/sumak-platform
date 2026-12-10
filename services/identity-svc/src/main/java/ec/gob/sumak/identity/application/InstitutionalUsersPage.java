package ec.gob.sumak.identity.application;

import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.RoleAssignment;
import java.util.List;
import java.util.UUID;

public record InstitutionalUsersPage(List<Edge> edges, String endCursor, boolean hasNextPage) {
  public InstitutionalUsersPage {
    edges = List.copyOf(edges);
  }

  public record Edge(String cursor, AccountSummary node) {}

  public record AccountSummary(
      UUID accountRef,
      String issuer,
      String staffSubject,
      AccountStatus status,
      List<RoleAssignment> roles,
      long version) {
    public AccountSummary {
      roles = List.copyOf(roles);
    }
  }
}
