package ec.gob.sumak.config.architecture.fixtures.application;

import ec.gob.sumak.config.architecture.fixtures.adapter.out.LeakyOutboundAdapter;
import ec.gob.sumak.config.architecture.fixtures.domain.LeakyDomain;
import java.sql.Connection;
import org.apache.kafka.common.KafkaException;

/** Violating fixture: application using an adapter, persistence and transport types. */
public final class LeakyApplication {
  LeakyDomain domain;
  LeakyOutboundAdapter adapter;
  Connection connection;
  KafkaException kafka;
}
