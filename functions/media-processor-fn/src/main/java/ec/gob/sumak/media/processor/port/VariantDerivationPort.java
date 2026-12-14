package ec.gob.sumak.media.processor.port;

import ec.gob.sumak.media.processor.model.InspectedObject;
import java.util.List;

public interface VariantDerivationPort {
  List<String> deriveSafeVariants(InspectedObject object);
}
