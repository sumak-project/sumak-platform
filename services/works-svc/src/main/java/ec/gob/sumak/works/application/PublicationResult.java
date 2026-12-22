package ec.gob.sumak.works.application;

import java.util.UUID;

public record PublicationResult(UUID workRef, long publicationVersion, long version) {}
