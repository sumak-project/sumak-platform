package ec.gob.sumak.config.architecture.fixtures.adapter.out;

import org.springframework.web.bind.annotation.RestController;

/** Violating fixture. Abstract so that component scanning in application tests skips it. */
@RestController
public abstract class LeakyRestController {}
