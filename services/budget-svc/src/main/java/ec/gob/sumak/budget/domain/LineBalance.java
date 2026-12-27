package ec.gob.sumak.budget.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * What a budget line can still commit: approved (codified) minus committed. {@code published} is
 * false while the owning budget version is a draft.
 */
public record LineBalance(
    UUID lineRef, BigDecimal codified, BigDecimal committed, boolean published) {
  public LineBalance {
    Objects.requireNonNull(lineRef, "lineRef");
    Objects.requireNonNull(codified, "codified");
    Objects.requireNonNull(committed, "committed");
  }

  public BigDecimal available() {
    return codified.subtract(committed);
  }
}
