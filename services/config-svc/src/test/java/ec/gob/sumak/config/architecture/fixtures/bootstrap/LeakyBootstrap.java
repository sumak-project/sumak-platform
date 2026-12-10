package ec.gob.sumak.config.architecture.fixtures.bootstrap;

import io.grpc.Status;
import javax.sql.DataSource;

/** Violating fixture: persistence and transport types outside the adapters. */
public final class LeakyBootstrap {
  DataSource dataSource;
  Status grpc;
}
