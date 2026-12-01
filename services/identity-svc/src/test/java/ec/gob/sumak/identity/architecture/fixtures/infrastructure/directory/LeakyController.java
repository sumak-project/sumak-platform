package ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory;

import org.springframework.stereotype.Controller;

/** Violating fixture. Abstract so that component scanning in application tests skips it. */
@Controller
public abstract class LeakyController {}
