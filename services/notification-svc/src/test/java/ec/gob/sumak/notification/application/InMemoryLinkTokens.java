package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.LinkTokenStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** In-memory link tokens for unit tests; keys are the stored hashes only. */
public final class InMemoryLinkTokens implements LinkTokenStore {
  public static final class Row {
    public UUID recipient;
    public String name;
    public String phoneHash;
    public Instant expiresAt;
    public Instant usedAt;
    public String chatHash;
  }

  public final Map<String, Row> rows = new LinkedHashMap<>();

  @Override
  public void issue(
      String tokenHash, UUID recipient, String name, String phoneHash, Instant expiresAt) {
    rows.values().removeIf(r -> r.recipient.equals(recipient) && r.usedAt == null);
    var row = new Row();
    row.recipient = recipient;
    row.name = name;
    row.phoneHash = phoneHash;
    row.expiresAt = expiresAt;
    rows.put(tokenHash, row);
  }

  @Override
  public Optional<Claim> claim(String tokenHash, String chatHash, Instant now) {
    var row = rows.get(tokenHash);
    if (row == null) {
      return Optional.empty();
    }
    if (row.usedAt == null && row.expiresAt.isAfter(now)) {
      row.usedAt = now;
      row.chatHash = chatHash;
      return Optional.of(new Claim(row.recipient, row.name, row.phoneHash, false));
    }
    return chatHash.equals(row.chatHash)
        ? Optional.of(new Claim(row.recipient, row.name, row.phoneHash, true))
        : Optional.empty();
  }

  @Override
  public boolean hasPending(UUID recipient, Instant now) {
    return rows.values().stream()
        .anyMatch(
            r -> r.recipient.equals(recipient) && r.usedAt == null && r.expiresAt.isAfter(now));
  }

  @Override
  public int purgeBefore(Instant cutoff) {
    int before = rows.size();
    rows.values()
        .removeIf(
            r -> r.expiresAt.isBefore(cutoff) || (r.usedAt != null && r.usedAt.isBefore(cutoff)));
    return before - rows.size();
  }
}
