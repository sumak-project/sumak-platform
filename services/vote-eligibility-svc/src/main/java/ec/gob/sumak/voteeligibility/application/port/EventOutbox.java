package ec.gob.sumak.voteeligibility.application.port;

/** Write side of the outbox; it joins the transaction of the state change. */
public interface EventOutbox {
  void add(VoteEvent event);
}
