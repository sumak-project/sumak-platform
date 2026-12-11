package ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory;

import com.google.protobuf.Timestamp;
import com.nimbusds.jose.JWSAlgorithm;
import ec.gob.sumak.identity.architecture.fixtures.IdentityServiceApplication;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.config.FixtureConfig;
import ec.gob.sumak.identity.architecture.fixtures.infrastructure.persistence.FixtureRepository;
import ec.gob.sumak.identity.domain.AccountStatus;
import io.grpc.Status;
import java.sql.Connection;
import javax.sql.DataSource;
import org.apache.kafka.common.KafkaException;
import org.springframework.security.oauth2.jwt.Jwt;

/** Violating fixture: an adapter that holds every dependency it must not have. */
public final class LeakyAdapter {
  Status grpc;
  Timestamp protobuf;
  JWSAlgorithm jose;
  Jwt jwt;
  KafkaException kafka;
  Connection connection;
  DataSource dataSource;
  FixtureRepository otherAdapter;
  FixtureConfig wiring;
  IdentityServiceApplication bootstrap;
  AccountStatus foreignModule;
}
