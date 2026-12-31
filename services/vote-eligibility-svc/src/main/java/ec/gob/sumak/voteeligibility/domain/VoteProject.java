package ec.gob.sumak.voteeligibility.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * A participatory project listed under an option (program): name in Spanish with an optional Kichwa
 * name, planned duration and cost in USD. Duration has one decimal (1.5 months), cost two.
 * Immutable.
 */
public final class VoteProject {
  static final int MAX_NAME = 200;
  private static final BigDecimal MAX_DURATION = new BigDecimal("9999.9");
  private static final BigDecimal MAX_COST = new BigDecimal("999999999999.99");

  private final UUID id;
  private final String name;
  private final String nameKi;
  private final BigDecimal durationValue;
  private final DurationUnit durationUnit;
  private final BigDecimal costUsd;

  public VoteProject(
      UUID id,
      String name,
      String nameKi,
      BigDecimal durationValue,
      DurationUnit durationUnit,
      BigDecimal costUsd) {
    this.id = Objects.requireNonNull(id, "id");
    this.name = Checks.text(name, "projectName", MAX_NAME);
    this.nameKi = nameKi == null ? null : Checks.text(nameKi, "project nameKi", MAX_NAME);
    this.durationValue = scaled(durationValue, 1, "duration");
    if (this.durationValue.signum() <= 0 || this.durationValue.compareTo(MAX_DURATION) > 0) {
      throw new InvalidVoteProcessException("duration must be positive and at most 9999.9");
    }
    this.durationUnit = Objects.requireNonNull(durationUnit, "durationUnit");
    this.costUsd = scaled(costUsd, 2, "cost");
    if (this.costUsd.signum() < 0 || this.costUsd.compareTo(MAX_COST) > 0) {
      throw new InvalidVoteProcessException("cost must not be negative");
    }
  }

  private static BigDecimal scaled(BigDecimal value, int scale, String name) {
    Objects.requireNonNull(value, name);
    try {
      return value.setScale(scale, RoundingMode.UNNECESSARY);
    } catch (ArithmeticException tooPrecise) {
      throw new InvalidVoteProcessException(name + " has more than " + scale + " decimals");
    }
  }

  public UUID id() {
    return id;
  }

  public String name() {
    return name;
  }

  public java.util.Optional<String> nameKi() {
    return java.util.Optional.ofNullable(nameKi);
  }

  public BigDecimal durationValue() {
    return durationValue;
  }

  public DurationUnit durationUnit() {
    return durationUnit;
  }

  public BigDecimal costUsd() {
    return costUsd;
  }

  @Override
  public String toString() {
    return "VoteProject[id=" + id + "]";
  }
}
