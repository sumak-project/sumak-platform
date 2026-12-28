package ec.gob.sumak.media.application.port;

/** Write side of the outbox; it joins the transaction of the state change. */
public interface EventOutbox {
  void add(MediaEvent event);
}
