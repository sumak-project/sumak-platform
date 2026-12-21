package ec.gob.sumak.geo.domain;

import java.util.UUID;

/** A parish of the published territory version. */
public record Parish(UUID ref, String code, String name, long territoryVersion) {}
