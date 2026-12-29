package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.budget.BudgetBackend;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.AddBudgetLineInput;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.AddBudgetProgramInput;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.AddFundingSourceInput;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.CloseFiscalYearInput;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.CreateBudgetVersionInput;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.CreateFiscalYearInput;
import ec.gob.sumak.bffadmin.graphql.BudgetRequests.PublishBudgetVersionInput;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Municipal budget operations. A rejected caller fails before its arguments are mapped and never
 * reaches the backend; budget-svc decides every role and scope.
 */
@Controller
class BudgetController {
  private final BudgetBackend backend;

  BudgetController(BudgetBackend backend) {
    this.backend = backend;
  }

  @QueryMapping
  Mono<BudgetViews.PublishedBudgetPage> publishedBudgets(
      @Argument Integer year,
      @Argument int first,
      @Argument String after,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.published(year, first, after))
        .flatMap(request -> backend.publishedBudgets(caller, request))
        .map(BudgetViews::page);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> createFiscalYear(
      @Argument CreateFiscalYearInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.createYear(input))
        .flatMap(request -> backend.createFiscalYear(caller, request))
        .map(BudgetViews::result);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> createBudgetVersion(
      @Argument CreateBudgetVersionInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.createVersion(input))
        .flatMap(request -> backend.createBudgetVersion(caller, request))
        .map(BudgetViews::result);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> addFundingSource(
      @Argument AddFundingSourceInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.fundingSource(input))
        .flatMap(request -> backend.addFundingSource(caller, request))
        .map(BudgetViews::result);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> addBudgetProgram(
      @Argument AddBudgetProgramInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.program(input))
        .flatMap(request -> backend.addBudgetProgram(caller, request))
        .map(BudgetViews::result);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> addBudgetLine(
      @Argument AddBudgetLineInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.line(input))
        .flatMap(request -> backend.addBudgetLine(caller, request))
        .map(BudgetViews::result);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> publishBudgetVersion(
      @Argument PublishBudgetVersionInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.publish(input))
        .flatMap(request -> backend.publishBudgetVersion(caller, request))
        .map(BudgetViews::result);
  }

  @MutationMapping
  Mono<BudgetViews.CommandResult> closeFiscalYear(
      @Argument CloseFiscalYearInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> BudgetRequests.close(input))
        .flatMap(request -> backend.closeFiscalYear(caller, request))
        .map(BudgetViews::result);
  }
}
