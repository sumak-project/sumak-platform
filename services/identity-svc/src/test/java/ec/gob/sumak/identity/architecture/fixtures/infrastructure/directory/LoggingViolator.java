package ec.gob.sumak.identity.architecture.fixtures.infrastructure.directory;

import java.util.logging.Logger;

/** Violating fixture for the logging guards: console output, stack traces and JUL. */
public final class LoggingViolator {
  private static final Logger JUL = Logger.getLogger("violator");

  void run(Exception failure) {
    System.out.println("never");
    System.err.println("never");
    failure.printStackTrace();
    JUL.info("never");
  }
}
