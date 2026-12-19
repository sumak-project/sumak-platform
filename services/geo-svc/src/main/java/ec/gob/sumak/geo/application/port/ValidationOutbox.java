package ec.gob.sumak.geo.application.port;

import ec.gob.sumak.geo.application.OutboxEvent;

public interface ValidationOutbox {
  boolean append(OutboxEvent event);
}
