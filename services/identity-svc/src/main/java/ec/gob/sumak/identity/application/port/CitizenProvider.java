package ec.gob.sumak.identity.application.port;

import ec.gob.sumak.identity.application.CitizenRegistration;

public interface CitizenProvider {
  boolean create(CitizenRegistration registration);
}
