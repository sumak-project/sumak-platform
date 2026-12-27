package ec.gob.sumak.budget.domain;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** A calendar fiscal year in USD. {@code version} is the optimistic row version. */
public record FiscalYear(
    UUID id,
    int year,
    LocalDate startsOn,
    LocalDate endsOn,
    FiscalYearStatus status,
    long version) {
  public static final int MIN_YEAR = 2000;
  public static final int MAX_YEAR = 2100;

  public FiscalYear {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(startsOn, "startsOn");
    Objects.requireNonNull(endsOn, "endsOn");
    Objects.requireNonNull(status, "status");
    if (year < MIN_YEAR || year > MAX_YEAR) {
      throw new IllegalArgumentException("year must be " + MIN_YEAR + ".." + MAX_YEAR);
    }
  }

  public static FiscalYear open(UUID id, int year) {
    if (year < MIN_YEAR || year > MAX_YEAR) {
      throw new IllegalArgumentException("year must be " + MIN_YEAR + ".." + MAX_YEAR);
    }
    return new FiscalYear(
        id, year, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), FiscalYearStatus.DRAFT, 1);
  }

  /** Every write goes through this check. */
  public void requireOpen() {
    if (status == FiscalYearStatus.CLOSED) {
      throw new FiscalYearClosedException();
    }
  }

  public FiscalYear close() {
    requireOpen();
    return new FiscalYear(id, year, startsOn, endsOn, FiscalYearStatus.CLOSED, version + 1);
  }
}
