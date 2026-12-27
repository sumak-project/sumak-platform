package ec.gob.sumak.works.application;

import ec.gob.sumak.works.application.port.PaymentVoucherRegistered;
import ec.gob.sumak.works.application.port.PaymentVouchers;
import ec.gob.sumak.works.application.port.VoucherInbox;
import ec.gob.sumak.works.application.port.VoucherOutbox;
import ec.gob.sumak.works.domain.PaymentVoucher;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Synthetic in-memory voucher ports; transactions are proven by the integration tests. */
public final class InMemoryVouchers implements PaymentVouchers, VoucherOutbox, VoucherInbox {
  public final Map<UUID, PaymentVoucher> byRequest = new LinkedHashMap<>();
  public final List<PaymentVoucherRegistered> events = new ArrayList<>();
  public final Map<UUID, String> inbox = new HashMap<>();

  @Override
  public Optional<PaymentVoucher> findByRequest(UUID requestRef) {
    return Optional.ofNullable(byRequest.get(requestRef));
  }

  @Override
  public Optional<PaymentVoucher> lockByRequest(UUID requestRef) {
    return findByRequest(requestRef);
  }

  @Override
  public boolean insert(PaymentVoucher voucher, UUID actorRef) {
    boolean certificateTaken =
        byRequest.values().stream()
            .anyMatch(v -> v.certificateRef().equals(voucher.certificateRef()));
    if (certificateTaken || byRequest.containsKey(voucher.requestRef())) {
      return false;
    }
    byRequest.put(voucher.requestRef(), voucher);
    return true;
  }

  @Override
  public void save(PaymentVoucher voucher) {
    byRequest.put(voucher.requestRef(), voucher);
  }

  @Override
  public void add(PaymentVoucherRegistered event) {
    events.add(event);
  }

  @Override
  public Receipt register(UUID eventId, String eventType, String digest) {
    var recorded = inbox.putIfAbsent(eventId, digest);
    if (recorded == null) {
      return Receipt.NEW;
    }
    return recorded.equals(digest) ? Receipt.DUPLICATE : Receipt.CONFLICT;
  }
}
