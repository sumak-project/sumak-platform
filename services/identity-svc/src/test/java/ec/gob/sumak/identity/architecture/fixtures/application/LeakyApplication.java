package ec.gob.sumak.identity.architecture.fixtures.application;

import ec.gob.sumak.identity.architecture.fixtures.domain.LeakyDomain;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.config.FixtureConfig;
import javax.sql.DataSource;

/** Violating fixture: application reaching infrastructure, with a cycle back from the domain. */
public final class LeakyApplication {
  LeakyDomain domain;
  FixtureConfig config;
  DataSource dataSource;
}
