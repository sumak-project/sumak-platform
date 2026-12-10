package ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory;

import org.springframework.web.bind.annotation.RestController;

/** Violating fixture. Abstract so that component scanning in application tests skips it. */
@RestController
public abstract class LeakyRestController {}
