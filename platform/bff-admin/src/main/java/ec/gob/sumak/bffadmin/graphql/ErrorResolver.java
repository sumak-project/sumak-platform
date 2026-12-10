package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.ApiError;
import graphql.GraphQLError;
import graphql.GraphqlErrorBuilder;
import graphql.schema.DataFetchingEnvironment;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.execution.DataFetcherExceptionResolverAdapter;
import org.springframework.stereotype.Component;

/** Gives every field failure a code; anything unexpected is {@code INTERNAL}. */
@Component
class ErrorResolver extends DataFetcherExceptionResolverAdapter {
  private static final Logger LOG = LoggerFactory.getLogger(ErrorResolver.class);

  @Override
  protected GraphQLError resolveToSingleError(Throwable failure, DataFetchingEnvironment field) {
    var code = ApiError.Code.INTERNAL;
    if (failure instanceof ApiError known) {
      code = known.code();
      LOG.atWarn()
          .addKeyValue("operation", field.getField().getName())
          .addKeyValue("error_code", code.name())
          .log("field rejected");
    } else {
      LOG.atError()
          .addKeyValue("operation", field.getField().getName())
          .addKeyValue("error_code", code.name())
          .setCause(failure)
          .log("unexpected resolver failure");
    }
    return GraphqlErrorBuilder.newError(field)
        .message(code.name())
        .extensions(Map.of("code", code))
        .build();
  }
}
