package ec.gob.sumak.media.processor.port;

import ec.gob.sumak.media.processor.model.InspectedObject;
import ec.gob.sumak.media.processor.model.S3ObjectCreated;

public interface ObjectInspectionPort {
  InspectedObject inspect(S3ObjectCreated event);
}
