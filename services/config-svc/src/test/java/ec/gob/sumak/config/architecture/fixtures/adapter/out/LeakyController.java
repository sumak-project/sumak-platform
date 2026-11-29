package ec.gob.sumak.config.architecture.fixtures.adapter.out;

import org.springframework.stereotype.Controller;

/** Violating fixture. Abstract so that component scanning in application tests skips it. */
@Controller
public abstract class LeakyController {}
