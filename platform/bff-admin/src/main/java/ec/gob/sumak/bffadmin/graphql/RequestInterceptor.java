package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.backend.GrpcClient;
import ec.gob.sumak.bffadmin.security.AccessTokenVerifier;
import ec.gob.sumak.bffadmin.telemetry.Tracing;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.observability.TraceMdc;
import graphql.ErrorClassification;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import graphql.language.SourceLocation;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.server.WebGraphQlInterceptor;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.graphql.server.WebGraphQlResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Verifies the bearer token once per request, off the event loop, and rewrites every error of the
 * response so that only a fixed code leaves the process.
 */
@Component
class RequestInterceptor implements WebGraphQlInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(RequestInterceptor.class);
  static final String CALLER = "caller";
  private static final String SCHEME = "Bearer ";

  private static final AttributeKey<String> GRAPHQL_OPERATION =
      AttributeKey.stringKey("graphql.operation.name");
  private static final AttributeKey<String> ERROR_CODE = AttributeKey.stringKey("error_code");

  private final AccessTokenVerifier tokens;
  private final OpenTelemetry telemetry;
  private final Tracer tracer;

  RequestInterceptor(AccessTokenVerifier tokens, OpenTelemetry telemetry) {
    this.tokens = tokens;
    this.telemetry = telemetry;
    this.tracer = telemetry.getTracer("ec.gob.sumak.bff-admin");
  }

  @Override
  public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
    return Mono.defer(
        () -> {
          var requestId = UUID.randomUUID().toString();
          var correlationId =
              CorrelationId.resolve(request.getHeaders().getFirst(CorrelationId.HEADER));
          var operation = operationOf(request);
          long start = System.nanoTime();
          // SERVER span, child of the caller traceparent when valid. Names are fixed or matched
          // against a strict pattern; the token, variables and response data never reach it.
          Span span;
          try (var correlation = CorrelationId.open(correlationId)) {
            span =
                tracer
                    .spanBuilder("graphql " + operation)
                    .setParent(Tracing.extract(telemetry, request.getHeaders()))
                    .setSpanKind(SpanKind.SERVER)
                    .setAttribute(GRAPHQL_OPERATION, operation)
                    .startSpan();
          }
          try (var correlation = CorrelationId.open(correlationId);
              var trace = TraceMdc.open(span)) {
            LOG.atInfo()
                .addKeyValue("operation", operation)
                .addKeyValue("correlation_id", correlationId)
                .log("graphql operation started");
          }
          var trace = Context.root().with(span);
          var deadline = GrpcClient.requestDeadline();
          String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
          return Mono.fromSupplier(
                  () -> authenticate(header, requestId, deadline, correlationId, span))
              .subscribeOn(Schedulers.boundedElastic())
              .flatMap(
                  caller -> {
                    var traced = caller.withTrace(trace);
                    request.configureExecutionInput(
                        (input, builder) -> builder.graphQLContext(Map.of(CALLER, traced)).build());
                    return chain.next(request);
                  })
              .map(response -> finish(sanitize(response), operation, correlationId, start, span))
              .doOnError(
                  failure -> {
                    span.recordException(failure);
                    span.setStatus(StatusCode.ERROR);
                  })
              .doFinally(signal -> span.end());
        });
  }

  private static String operationOf(WebGraphQlRequest request) {
    String name = request.getOperationName();
    return name != null && name.matches("[A-Za-z][A-Za-z0-9_]{0,63}") ? name : "anonymous";
  }

  /** Echoes the correlation id and logs the end of the operation without the response data. */
  private static WebGraphQlResponse finish(
      WebGraphQlResponse response, String operation, String correlationId, long start, Span span) {
    var errors = response.getExecutionResult().getErrors();
    var event =
        (errors.isEmpty() ? LOG.atInfo() : LOG.atWarn())
            .addKeyValue("operation", operation)
            .addKeyValue("correlation_id", correlationId)
            .addKeyValue("duration_ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    if (!errors.isEmpty()) {
      Object code = errors.get(0).getExtensions().get("code");
      event = event.addKeyValue("error_code", String.valueOf(code));
      span.setAttribute(ERROR_CODE, String.valueOf(code));
      span.setStatus(StatusCode.ERROR);
    }
    try (var correlation = CorrelationId.open(correlationId);
        var trace = TraceMdc.open(span)) {
      event.log(errors.isEmpty() ? "graphql operation completed" : "graphql operation failed");
    }
    response.getResponseHeaders().set(CorrelationId.HEADER, correlationId);
    return response;
  }

  private CallContext authenticate(
      String header, String requestId, io.grpc.Deadline deadline, String correlationId, Span span) {
    try (var scope = CorrelationId.open(correlationId);
        var trace = TraceMdc.open(span)) {
      return verify(header, requestId, deadline, correlationId);
    }
  }

  private CallContext verify(
      String header, String requestId, io.grpc.Deadline deadline, String correlationId) {
    if (header == null || !header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      LOG.atWarn().addKeyValue("error_code", "UNAUTHENTICATED").log("missing bearer credentials");
      return CallContext.rejected(
          ApiError.Code.UNAUTHENTICATED, requestId, deadline, correlationId);
    }
    String token = header.substring(SCHEME.length());
    java.util.Map<String, Object> claims;
    try {
      claims = tokens.verify(token);
    } catch (ApiError rejected) {
      LOG.atWarn().addKeyValue("error_code", rejected.code().name()).log("access token rejected");
      return CallContext.rejected(rejected.code(), requestId, deadline, correlationId);
    }
    LOG.atDebug().log("access token accepted");
    return CallContext.accepted(token, claims, requestId, deadline, correlationId);
  }

  private static WebGraphQlResponse sanitize(WebGraphQlResponse response) {
    ExecutionResult result = response.getExecutionResult();
    if (result.getErrors().isEmpty()) {
      return response;
    }
    // An error without data means the document or its variables were rejected before execution.
    var fallback =
        result.isDataPresent() ? ApiError.Code.INTERNAL : ApiError.Code.VALIDATION_FAILED;
    List<GraphQLError> errors =
        result.getErrors().stream().map(error -> sanitized(error, fallback)).toList();
    return response.transform(builder -> builder.errors(errors));
  }

  private static GraphQLError sanitized(GraphQLError error, ApiError.Code fallback) {
    Object declared = error.getExtensions() == null ? null : error.getExtensions().get("code");
    String code = declared instanceof ApiError.Code known ? known.name() : fallback.name();
    return new CodedError(code, error.getPath());
  }

  /** Message, code and path only; without an error type no classification is added. */
  private record CodedError(String code, List<Object> getPath) implements GraphQLError {
    @Override
    public String getMessage() {
      return code;
    }

    @Override
    public List<SourceLocation> getLocations() {
      return null;
    }

    @Override
    public ErrorClassification getErrorType() {
      return null;
    }

    @Override
    public Map<String, Object> getExtensions() {
      return Map.of("code", code);
    }
  }
}
