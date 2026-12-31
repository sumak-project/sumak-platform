package ec.gob.sumak.works.application.port;

/** Write side of the outbox; it joins the transaction of the state change. */
public interface EventOutbox {
  void add(WorkPublished event);

  void add(WorkChanged event);
}
