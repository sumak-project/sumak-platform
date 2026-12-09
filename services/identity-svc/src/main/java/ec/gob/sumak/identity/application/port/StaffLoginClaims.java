package ec.gob.sumak.identity.application.port;

import java.util.Optional;

/** Reads the staff login name from an access token that the identity provider already accepted. */
public interface StaffLoginClaims {
  /** The login name (the staff national identifier); empty when the token carries none. */
  Optional<String> loginName(String accessToken);
}
