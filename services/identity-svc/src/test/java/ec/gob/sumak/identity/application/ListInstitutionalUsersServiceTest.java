package ec.gob.sumak.identity.application;

import static ec.gob.sumak.identity.application.InstitutionalFakes.assignment;
import static ec.gob.sumak.identity.domain.AccountStatus.ACTIVE;
import static ec.gob.sumak.identity.domain.AccountStatus.SUSPENDED;
import static ec.gob.sumak.identity.domain.InstitutionalRole.SUPER_ADMINISTRATOR;
import static ec.gob.sumak.identity.domain.InstitutionalRole.WORKS_AND_FINANCE_ADMINISTRATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ListInstitutionalUsersServiceTest {

  private final InstitutionalFakes fakes = new InstitutionalFakes();
  private final ListInstitutionalUsersService service = fakes.listService();
  private final UUID admin = fakes.accounts.add(ACTIVE, 3, assignment(SUPER_ADMINISTRATOR));

  @Test
  void mapsTheAccountSummaryWithActiveRolesOnly() {
    var works = assignment(WORKS_AND_FINANCE_ADMINISTRATOR);
    UUID active = fakes.accounts.add(ACTIVE, 2, works);
    UUID suspended = fakes.accounts.add(SUSPENDED, 4, assignment(SUPER_ADMINISTRATOR));

    var page = service.list(query(null, null, null, 100));

    assertThat(page.edges()).hasSize(3);
    assertThat(page.hasNextPage()).isFalse();
    assertThat(page.endCursor()).isEqualTo(page.edges().get(2).cursor());
    var summary = node(page, active);
    assertThat(summary.issuer()).isEqualTo("https://issuer.example/oidc");
    assertThat(summary.staffSubject()).isEqualTo("synthetic-" + active);
    assertThat(summary.status()).isEqualTo(ACTIVE);
    assertThat(summary.roles()).containsExactly(works);
    assertThat(summary.version()).isEqualTo(2);
    assertThat(node(page, suspended).roles()).isEmpty();
  }

  @Test
  void walksEveryPageWithoutGapsOrRepeats() {
    for (int i = 0; i < 4; i++) {
      fakes.accounts.add(ACTIVE, 0);
    }
    var seen = new ArrayList<UUID>();
    var more = new ArrayList<Boolean>();
    String cursor = null;
    do {
      var page = service.list(query(null, null, cursor, 2));
      page.edges().forEach(edge -> seen.add(edge.node().accountRef()));
      more.add(page.hasNextPage());
      cursor = page.endCursor();
    } while (more.get(more.size() - 1));

    assertThat(more).containsExactly(true, true, false);
    assertThat(seen).hasSize(5).doesNotHaveDuplicates();
    assertThat(seen).extracting(UUID::toString).isSorted();
  }

  @Test
  void anExactlyFullPageHasNoNextPageAndAnEmptyResultHasNoCursor() {
    assertThat(service.list(query(null, null, null, 1)).hasNextPage()).isFalse();

    var empty = service.list(query(SUSPENDED, null, null, 1));
    assertThat(empty.edges()).isEmpty();
    assertThat(empty.endCursor()).isNull();
    assertThat(empty.hasNextPage()).isFalse();
  }

  @Test
  void passesStatusAndRoleFilters() {
    UUID works = fakes.accounts.add(ACTIVE, 0, assignment(WORKS_AND_FINANCE_ADMINISTRATOR));
    fakes.accounts.add(SUSPENDED, 0);

    assertThat(service.list(query(ACTIVE, WORKS_AND_FINANCE_ADMINISTRATOR, null, 10)).edges())
        .extracting(edge -> edge.node().accountRef())
        .containsExactly(works);
    assertThat(service.list(query(SUSPENDED, null, null, 10)).edges()).hasSize(1);
  }

  @Test
  void cursorIsBoundToActorAndFilters() {
    UUID second = fakes.accounts.add(ACTIVE, 0, assignment(SUPER_ADMINISTRATOR));
    String cursor = service.list(query(ACTIVE, null, null, 1)).endCursor();
    int calls = fakes.directoryCalls;

    for (var variant :
        List.of(
            new InstitutionalUsersQuery(second, ACTIVE, null, cursor, 1),
            query(null, null, cursor, 1),
            query(SUSPENDED, null, cursor, 1),
            query(ACTIVE, SUPER_ADMINISTRATOR, cursor, 1))) {
      assertThatThrownBy(() -> service.list(variant))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("invalid cursor");
    }
    assertThat(fakes.directoryCalls).isEqualTo(calls);
    // page size is not part of the binding
    assertThat(service.list(query(ACTIVE, null, cursor, 50)).edges()).hasSize(1);
  }

  @Test
  void malformedCursorsAreRejected() {
    String badId = encode("v1|" + admin + "|null|null|not-a-uuid");
    for (String cursor : List.of("", "!!!", encode("garbage"), badId)) {
      assertThatThrownBy(() -> service.list(query(null, null, cursor, 1)))
          .as(cursor)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("invalid cursor");
    }
    assertThat(fakes.directoryCalls).isZero();
  }

  @Test
  void queryValidatesPageSizeAndActor() {
    assertThat(query(null, null, null, 1).first()).isEqualTo(1);
    assertThat(query(null, null, null, 100).first()).isEqualTo(100);
    for (int first : new int[] {-1, 0, 101}) {
      assertThatThrownBy(() -> query(null, null, null, first))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new InstitutionalUsersQuery(null, null, null, null, 1))
        .isInstanceOf(NullPointerException.class);
  }

  private InstitutionalUsersQuery query(
      AccountStatus status, InstitutionalRole role, String cursor, int first) {
    return new InstitutionalUsersQuery(admin, status, role, cursor, first);
  }

  private static InstitutionalUsersPage.AccountSummary node(InstitutionalUsersPage page, UUID id) {
    return page.edges().stream()
        .map(InstitutionalUsersPage.Edge::node)
        .filter(summary -> summary.accountRef().equals(id))
        .findFirst()
        .orElseThrow();
  }

  private static String encode(String raw) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(raw.getBytes(StandardCharsets.UTF_8));
  }
}
