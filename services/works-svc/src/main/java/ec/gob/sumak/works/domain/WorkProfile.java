package ec.gob.sumak.works.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Tracking attributes of a work, all entered by administrators. Kichwa texts ({@code *Ki}) are
 * optional. The remaining amount is derived from the financial progress, never stored. {@code
 * phase} is 0 start, 1 works, 2 delivery.
 */
public record WorkProfile(
    String cup,
    String description,
    String titleKi,
    String descriptionKi,
    UUID programRef,
    UUID budgetLineRef,
    UUID sectorRef,
    String sectorName,
    String sectorNameKi,
    String categoryName,
    String categoryNameKi,
    String workType,
    int fiscalYear,
    LocalDate plannedStart,
    LocalDate plannedEnd,
    BigDecimal plannedAmount,
    BigDecimal physicalProgress,
    BigDecimal financialProgress,
    String supervisorName,
    int phase,
    boolean carryover) {
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  public WorkProfile {
    requireText(cup, "cup");
    requireText(description, "description");
    Objects.requireNonNull(programRef, "programRef");
    Objects.requireNonNull(budgetLineRef, "budgetLineRef");
    requireText(workType, "workType");
    Objects.requireNonNull(plannedStart, "plannedStart");
    Objects.requireNonNull(plannedEnd, "plannedEnd");
    if (plannedEnd.isBefore(plannedStart)) {
      throw new IllegalArgumentException("planned end precedes planned start");
    }
    Objects.requireNonNull(plannedAmount, "plannedAmount");
    if (plannedAmount.signum() < 0 || plannedAmount.scale() > 2) {
      throw new IllegalArgumentException("planned amount must be non-negative, two decimals");
    }
    if (fiscalYear < 2000 || fiscalYear > 2100) {
      throw new IllegalArgumentException("fiscal year out of range");
    }
    requirePercent(physicalProgress);
    requirePercent(financialProgress);
    sectorName = sectorName == null ? "" : sectorName;
    categoryName = categoryName == null ? "" : categoryName;
    supervisorName = supervisorName == null ? "" : supervisorName;
    if (phase < 0 || phase > 2) {
      throw new IllegalArgumentException("phase must be 0, 1 or 2");
    }
  }

  /** Investment still to spend: planned amount minus the accrued share. */
  public BigDecimal remainingAmount() {
    return plannedAmount
        .multiply(HUNDRED.subtract(financialProgress))
        .divide(HUNDRED, 2, RoundingMode.HALF_UP);
  }

  /** Whole months between the planned dates, at least one. */
  public int termMonths() {
    return (int) Math.max(1, ChronoUnit.MONTHS.between(plannedStart, plannedEnd));
  }

  WorkProfile withTitleKi(String newTitleKi) {
    return new WorkProfile(
        cup,
        description,
        newTitleKi,
        descriptionKi,
        programRef,
        budgetLineRef,
        sectorRef,
        sectorName,
        sectorNameKi,
        categoryName,
        categoryNameKi,
        workType,
        fiscalYear,
        plannedStart,
        plannedEnd,
        plannedAmount,
        physicalProgress,
        financialProgress,
        supervisorName,
        phase,
        carryover);
  }

  WorkProfile withProgress(BigDecimal physical, BigDecimal financial, int newPhase) {
    return new WorkProfile(
        cup,
        description,
        titleKi,
        descriptionKi,
        programRef,
        budgetLineRef,
        sectorRef,
        sectorName,
        sectorNameKi,
        categoryName,
        categoryNameKi,
        workType,
        fiscalYear,
        plannedStart,
        plannedEnd,
        plannedAmount,
        physical,
        financial,
        supervisorName,
        newPhase,
        carryover);
  }

  private static void requirePercent(BigDecimal value) {
    Objects.requireNonNull(value, "progress");
    if (value.signum() < 0 || value.compareTo(HUNDRED) > 0) {
      throw new IllegalArgumentException("progress must be between 0 and 100");
    }
  }

  private static void requireText(String value, String name) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
  }
}
