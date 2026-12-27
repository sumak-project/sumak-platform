package ec.gob.sumak.budget.application.port;

import java.util.UUID;

/** Consumer deduplication; it joins the transaction of the use case. */
public interface FundsInbox {
  enum Receipt {
    /** First time: apply the event. */
    NEW,
    /** Same id and content seen before: no effect. */
    DUPLICATE,
    /** Same id with other content: never apply. */
    CONFLICT
  }

  Receipt register(UUID eventId, String eventType, String digest);
}
