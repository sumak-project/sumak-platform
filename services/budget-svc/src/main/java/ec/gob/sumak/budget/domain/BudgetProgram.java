package ec.gob.sumak.budget.domain;

import java.util.Objects;
import java.util.UUID;

/** A program of the municipal plan. {@code parishRef} is optional (null). */
public record BudgetProgram(
    UUID id, UUID fiscalYearId, String code, String name, String description, UUID parishRef) {
  public BudgetProgram {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(fiscalYearId, "fiscalYearId");
    Objects.requireNonNull(description, "description");
    code = Text.required(code, "code", 40);
    name = Text.required(name, "name", 200);
  }

  public static BudgetProgram of(
      UUID id, UUID fiscalYearId, String code, String name, String description, UUID parishRef) {
    return new BudgetProgram(id, fiscalYearId, code, name, description, parishRef);
  }
}
