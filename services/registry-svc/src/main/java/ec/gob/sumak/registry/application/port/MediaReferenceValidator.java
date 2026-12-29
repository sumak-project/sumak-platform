package ec.gob.sumak.registry.application.port;

import java.util.UUID;

/** Checks, through the media-svc contract, that a batch file reference is a usable private file. */
public interface MediaReferenceValidator {
  boolean isUsableRegistryFile(UUID objectRef);
}
