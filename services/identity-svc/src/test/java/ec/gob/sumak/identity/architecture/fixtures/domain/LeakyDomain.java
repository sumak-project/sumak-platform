package ec.gob.sumak.identity.architecture.fixtures.domain;

import ec.gob.sumak.identity.architecture.fixtures.application.LeakyApplication;
import org.slf4j.Logger;

/** Violating fixture: domain reaching outward and using a library. */
public final class LeakyDomain {
  LeakyApplication application;
  Logger logger;
}
