package ec.gob.sumak.identity.infrastructure.directory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ec.gob.sumak.identity.domain.InstitutionalRole;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ApprovedGroupRolesTest {
  private static final Path FILE = Path.of("config/approved-groups.properties");

  private static InputStream text(String content) {
    return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void loadsTheVersionedFile() throws IOException {
    try (InputStream in = Files.newInputStream(FILE)) {
      ApprovedGroupRoles roles = ApprovedGroupRoles.load(in);

      assertThat(roles.rolesFor(Set.of("sumak-super-admins", "sumak-communication")))
          .containsExactlyInAnyOrder(
              InstitutionalRole.SUPER_ADMINISTRATOR,
              InstitutionalRole.SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION);
    }
  }

  @Test
  void matchesGroupNamesCaseInsensitively() {
    ApprovedGroupRoles roles = ApprovedGroupRoles.load(text("Sumak-Admins=SUPER_ADMINISTRATOR\n"));

    assertThat(roles.rolesFor(Set.of("SUMAK-ADMINS")))
        .containsExactly(InstitutionalRole.SUPER_ADMINISTRATOR);
    assertThat(roles.rolesFor(Set.of(" sumak-admins ")))
        .containsExactly(InstitutionalRole.SUPER_ADMINISTRATOR);
  }

  @Test
  void unknownGroupGrantsNothing() {
    ApprovedGroupRoles roles = ApprovedGroupRoles.load(text("a=SUPER_ADMINISTRATOR\n"));

    assertThat(roles.rolesFor(Set.of("unknown", "b"))).isEmpty();
    assertThat(roles.rolesFor(Set.of())).isEmpty();
  }

  @Test
  void invalidRoleNameFailsLoading() {
    assertThatThrownBy(() -> ApprovedGroupRoles.load(text("a=NOT_A_ROLE\n")))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
