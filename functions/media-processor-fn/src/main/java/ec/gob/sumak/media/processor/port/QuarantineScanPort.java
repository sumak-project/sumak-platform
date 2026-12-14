package ec.gob.sumak.media.processor.port;

import ec.gob.sumak.media.processor.model.InspectedObject;

public interface QuarantineScanPort {
  boolean isSafe(InspectedObject object);
}
