package ec.gob.sumak.identity.infrastructure.persistence;

import ec.gob.sumak.identity.application.port.StaffRegistry;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the national identifiers from the GAD staff registry, a database identity does not own. The
 * connection is read-only and only the identifier column is selected.
 */
public final class JdbcGadStaffRegistry implements StaffRegistry {
  private static final Logger LOG = LoggerFactory.getLogger(JdbcGadStaffRegistry.class);
  private static final String QUERY =
      "SELECT national_id FROM gad_staff_registry ORDER BY national_id";

  private final String url;
  private final String username;
  private final String password;

  public JdbcGadStaffRegistry(String url, String username, String password) {
    this.url = Objects.requireNonNull(url, "url");
    this.username = Objects.requireNonNull(username, "username");
    this.password = Objects.requireNonNull(password, "password");
  }

  @Override
  public List<String> nationalIds() {
    try (var connection = DriverManager.getConnection(url, username, password)) {
      connection.setReadOnly(true);
      try (var statement = connection.createStatement();
          var result = statement.executeQuery(QUERY)) {
        var ids = new ArrayList<String>();
        while (result.next()) {
          ids.add(result.getString(1));
        }
        LOG.debug("staff registry read rows={}", ids.size());
        return ids;
      }
    } catch (SQLException failure) {
      LOG.error("staff registry read failed error_code=REGISTRY_UNAVAILABLE", failure);
      throw new IllegalStateException("staff registry is unavailable", failure);
    }
  }
}
