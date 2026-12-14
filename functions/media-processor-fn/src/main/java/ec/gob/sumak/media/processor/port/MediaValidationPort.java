package ec.gob.sumak.media.processor.port;

import ec.gob.sumak.media.processor.model.CompleteMediaValidationCommand;

public interface MediaValidationPort {
  void complete(CompleteMediaValidationCommand command);
}
