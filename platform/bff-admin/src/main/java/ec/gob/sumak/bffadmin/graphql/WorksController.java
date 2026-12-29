package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.graphql.WorksRequests.PublishWorkInput;
import ec.gob.sumak.bffadmin.graphql.WorksRequests.RegisterPaymentVoucherInput;
import ec.gob.sumak.bffadmin.works.WorksBackend;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Works operations. A rejected caller fails before its arguments are mapped and never reaches the
 * backend; works-svc decides every role and scope.
 */
@Controller
class WorksController {
  private final WorksBackend backend;

  WorksController(WorksBackend backend) {
    this.backend = backend;
  }

  @QueryMapping
  Mono<WorksViews.WorkPage> works(
      @Argument String parishRef,
      @Argument int first,
      @Argument String after,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> WorksRequests.works(parishRef, first, after))
        .flatMap(request -> backend.works(caller, request))
        .map(WorksViews::page);
  }

  @MutationMapping
  Mono<WorksViews.WorkPublication> publishWork(
      @Argument PublishWorkInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> WorksRequests.publish(input))
        .flatMap(request -> backend.publishWork(caller, request))
        .map(WorksViews::publication);
  }

  @MutationMapping
  Mono<WorksViews.PaymentVoucher> registerPaymentVoucher(
      @Argument RegisterPaymentVoucherInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> WorksRequests.voucher(input))
        .flatMap(request -> backend.registerPaymentVoucher(caller, request))
        .map(WorksViews::voucher);
  }
}
