package ec.gob.sumak.config.architecture.fixtures.domain;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.config.architecture.fixtures.application.LeakyApplication;
import org.slf4j.Logger;

/** Violating fixture: domain reaching outward and using libraries. */
public final class LeakyDomain {
  LeakyApplication application;
  Logger logger;
  Timestamp protobuf;
}
