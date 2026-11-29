package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import ec.gob.sumak.bffadmin.identity.CallContext;
import ec.gob.sumak.bffadmin.identity.IdentityBackend;
import ec.gob.sumak.bffadmin.security.AccessTokenVerifier;
import graphql.ErrorClassification;
import graphql.ExecutionResult;
import graphql.GraphQLError;
import graphql.language.SourceLocation;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
  static final String CALLER = "caller";
  private static final String SCHEME = "Bearer ";

  private final AccessTokenVerifier tokens;

  RequestInterceptor(AccessTokenVerifier tokens) {
    this.tokens = tokens;
  }

  @Override
  public Mono<WebGraphQlResponse> intercept(WebGraphQlRequest request, Chain chain) {
    return Mono.defer(
        () -> {
          var requestId = UUID.randomUUID().toString();
          var deadline = IdentityBackend.requestDeadline();
          String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
          return Mono.fromSupplier(() -> authenticate(header, requestId, deadline))
              .subscribeOn(Schedulers.boundedElastic())
              .flatMap(
                  caller -> {
                    request.configureExecutionInput(
                        (input, builder) -> builder.graphQLContext(Map.of(CALLER, caller)).build());
                    return chain.next(request);
                  })
              .map(RequestInterceptor::sanitize);
        });
  }

  private CallContext authenticate(String header, String requestId, io.grpc.Deadline deadline) {
    if (header == null || !header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      return CallContext.rejected(ApiError.Code.UNAUTHENTICATED, requestId, deadline);
    }
    String token = header.substring(SCHEME.length());
    try {
      tokens.verify(token);
    } catch (ApiError rejected) {
      return CallContext.rejected(rejected.code(), requestId, deadline);
    }
    return CallContext.accepted(token, requestId, deadline);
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
