package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.citizen.GeoBackend;
import ec.gob.sumak.bffadmin.citizen.IncidentBackend;
import ec.gob.sumak.bffadmin.graphql.CitizenRequests.ReportIncidentInput;
import java.util.List;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Citizen incident and parish operations. A rejected caller fails before its arguments are mapped
 * and never reaches a backend. Incident text and coordinates are never logged here.
 */
@Controller
class CitizenController {
  private final IncidentBackend incidents;
  private final GeoBackend geo;

  CitizenController(IncidentBackend incidents, GeoBackend geo) {
    this.incidents = incidents;
    this.geo = geo;
  }

  @MutationMapping
  Mono<CitizenViews.ReportIncidentResult> reportIncident(
      @Argument ReportIncidentInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> CitizenRequests.report(caller, input))
        .flatMap(request -> incidents.reportIncident(caller, request))
        .map(CitizenViews::accepted);
  }

  @QueryMapping
  Mono<CitizenViews.Incident> incident(
      @Argument String incidentId, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> CitizenRequests.incident(caller, incidentId))
        .flatMap(request -> incidents.incident(caller, request))
        .map(response -> CitizenViews.incident(response.getIncident()));
  }

  @QueryMapping
  Mono<CitizenViews.IncidentPage> myIncidents(
      @Argument int first,
      @Argument String after,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> CitizenRequests.mine(caller, first, after))
        .flatMap(request -> incidents.myIncidents(caller, request))
        .map(CitizenViews::page);
  }

  @QueryMapping
  Mono<List<CitizenViews.Parish>> parishes(
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, CitizenRequests::parishes)
        .flatMap(request -> geo.parishes(caller, request))
        .map(CitizenViews::parishes);
  }
}
