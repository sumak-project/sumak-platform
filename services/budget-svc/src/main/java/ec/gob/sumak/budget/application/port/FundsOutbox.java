package ec.gob.sumak.budget.application.port;

/** Write side of the outbox for the funds outcome; it joins the transaction of the decision. */
public interface FundsOutbox {
  void add(FundsReserved event);

  void add(FundsRejected event);
}
