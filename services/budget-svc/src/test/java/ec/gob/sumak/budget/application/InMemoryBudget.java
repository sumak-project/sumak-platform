package ec.gob.sumak.budget.application;

import ec.gob.sumak.budget.application.port.BudgetLines;
import ec.gob.sumak.budget.application.port.BudgetPublished;
import ec.gob.sumak.budget.application.port.BudgetVersions;
import ec.gob.sumak.budget.application.port.ClassifierCatalog;
import ec.gob.sumak.budget.application.port.CommandLog;
import ec.gob.sumak.budget.application.port.EventOutbox;
import ec.gob.sumak.budget.application.port.FiscalYears;
import ec.gob.sumak.budget.application.port.FundingSources;
import ec.gob.sumak.budget.application.port.Programs;
import ec.gob.sumak.budget.application.port.PublishedBudget;
import ec.gob.sumak.budget.application.port.PublishedBudgets;
import ec.gob.sumak.budget.application.port.UnitOfWork;
import ec.gob.sumak.budget.domain.BudgetLine;
import ec.gob.sumak.budget.domain.BudgetProgram;
import ec.gob.sumak.budget.domain.BudgetVersion;
import ec.gob.sumak.budget.domain.FiscalYear;
import ec.gob.sumak.budget.domain.FundingSource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Synthetic in-memory ports; no rollback, transactions are proven by the integration tests. */
public final class InMemoryBudget
    implements FiscalYears,
        BudgetVersions,
        Programs,
        FundingSources,
        ClassifierCatalog,
        BudgetLines,
        CommandLog,
        EventOutbox,
        UnitOfWork,
        PublishedBudgets {
  public final Map<UUID, FiscalYear> years = new LinkedHashMap<>();
  public final Map<UUID, BudgetVersion> versions = new LinkedHashMap<>();
  public final Map<UUID, BudgetProgram> programs = new LinkedHashMap<>();
  public final Map<UUID, FundingSource> sources = new LinkedHashMap<>();
  public final List<BudgetLine> lines = new ArrayList<>();
  public final Set<UUID> classifierItems = new HashSet<>();
  public final Map<String, Entry> commands = new HashMap<>();
  public final List<BudgetPublished> events = new ArrayList<>();
  public final Map<UUID, UUID> approvers = new HashMap<>();

  public FiscalYear year(int year) {
    var created = FiscalYear.open(UUID.randomUUID(), year);
    years.put(created.id(), created);
    return created;
  }

  public BudgetVersion draftVersion(FiscalYear year) {
    var created = BudgetVersion.draft(UUID.randomUUID(), year.id(), nextNumber(year.id()));
    versions.put(created.id(), created);
    return created;
  }

  public BudgetProgram program(FiscalYear year, String code) {
    var created = BudgetProgram.of(UUID.randomUUID(), year.id(), code, "Program", "", null);
    programs.put(created.id(), created);
    return created;
  }

  public FundingSource source(FiscalYear year, String code) {
    var created =
        FundingSource.of(
            UUID.randomUUID(),
            year.id(),
            code,
            "Source",
            ec.gob.sumak.budget.domain.FundingKind.TAX,
            BigDecimal.TEN);
    sources.put(created.id(), created);
    return created;
  }

  public UUID classifierItem() {
    var id = UUID.randomUUID();
    classifierItems.add(id);
    return id;
  }

  @Override
  public Optional<FiscalYear> lockYear(UUID id) {
    return Optional.ofNullable(years.get(id));
  }

  @Override
  public boolean insert(FiscalYear year) {
    if (years.values().stream().anyMatch(y -> y.year() == year.year())) {
      return false;
    }
    years.put(year.id(), year);
    return true;
  }

  @Override
  public void saveClosed(FiscalYear closed) {
    years.put(closed.id(), closed);
  }

  @Override
  public Optional<BudgetVersion> lockVersion(UUID id) {
    return Optional.ofNullable(versions.get(id));
  }

  @Override
  public int nextNumber(UUID fiscalYearId) {
    return versions.values().stream()
            .filter(v -> v.fiscalYearId().equals(fiscalYearId))
            .mapToInt(BudgetVersion::number)
            .max()
            .orElse(0)
        + 1;
  }

  @Override
  public void insert(BudgetVersion version) {
    versions.put(version.id(), version);
  }

  @Override
  public void savePublication(BudgetVersion published, UUID actorRef) {
    versions.put(published.id(), published);
    approvers.put(published.id(), actorRef);
  }

  @Override
  public Optional<BudgetProgram> findProgram(UUID id) {
    return Optional.ofNullable(programs.get(id));
  }

  @Override
  public boolean insert(BudgetProgram program) {
    if (programs.values().stream()
        .anyMatch(
            p ->
                p.fiscalYearId().equals(program.fiscalYearId())
                    && p.code().equals(program.code()))) {
      return false;
    }
    programs.put(program.id(), program);
    return true;
  }

  @Override
  public Optional<FundingSource> findSource(UUID id) {
    return Optional.ofNullable(sources.get(id));
  }

  @Override
  public boolean insert(FundingSource source) {
    if (sources.values().stream()
        .anyMatch(
            s ->
                s.fiscalYearId().equals(source.fiscalYearId()) && s.code().equals(source.code()))) {
      return false;
    }
    sources.put(source.id(), source);
    return true;
  }

  @Override
  public boolean exists(UUID classifierItemRef) {
    return classifierItems.contains(classifierItemRef);
  }

  @Override
  public boolean insert(BudgetLine line) {
    boolean duplicate =
        lines.stream()
            .anyMatch(
                l ->
                    l.budgetVersionId().equals(line.budgetVersionId())
                        && l.programId().equals(line.programId())
                        && l.classifierItemId().equals(line.classifierItemId())
                        && l.fundingSourceId().equals(line.fundingSourceId()));
    if (!duplicate) {
      lines.add(line);
    }
    return !duplicate;
  }

  @Override
  public Optional<Entry> find(UUID actorRef, String operation, UUID commandId) {
    return Optional.ofNullable(commands.get(actorRef + ":" + operation + ":" + commandId));
  }

  @Override
  public boolean record(UUID actorRef, String operation, UUID commandId, Entry entry) {
    return commands.putIfAbsent(actorRef + ":" + operation + ":" + commandId, entry) == null;
  }

  @Override
  public void add(BudgetPublished event) {
    events.add(event);
  }

  @Override
  public <T> T execute(Supplier<T> work) {
    return work.get();
  }

  @Override
  public List<PublishedBudget> published(Integer year, Position after, int limit) {
    Comparator<BudgetVersion> newestFirst =
        Comparator.comparing(BudgetVersion::publishedAt)
            .thenComparing(v -> v.id().toString())
            .reversed();
    return versions.values().stream()
        .filter(v -> v.publishedAt() != null)
        .filter(v -> year == null || years.get(v.fiscalYearId()).year() == year)
        .sorted(newestFirst)
        .filter(
            v ->
                after == null
                    || v.publishedAt().isBefore(after.publishedAt())
                    || v.publishedAt().equals(after.publishedAt())
                        && v.id().toString().compareTo(after.budgetVersionRef().toString()) < 0)
        .limit(limit)
        .map(
            v ->
                new PublishedBudget(
                    v.id(),
                    years.get(v.fiscalYearId()).year(),
                    v.number(),
                    v.publishedAt(),
                    total(v.id(), l -> l.amounts().codified()),
                    total(v.id(), l -> l.amounts().committed()),
                    total(v.id(), l -> l.amounts().accrued()),
                    lines.stream().filter(l -> l.budgetVersionId().equals(v.id())).count()))
        .toList();
  }

  private BigDecimal total(UUID version, java.util.function.Function<BudgetLine, BigDecimal> of) {
    return lines.stream()
        .filter(l -> l.budgetVersionId().equals(version))
        .map(of)
        .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
  }
}
