package ec.gob.sumak.ballot.application.port;

/** Transactional outbox: {@code add} joins the transaction of the state change. */
public interface EventOutbox {
  void add(BallotEvent event);
}
