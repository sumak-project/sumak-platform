package ec.gob.sumak.bffadmin.graphql;

import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.StringValue;
import graphql.language.Value;
import graphql.schema.Coercing;
import graphql.schema.CoercingParseLiteralException;
import graphql.schema.CoercingParseValueException;
import graphql.schema.CoercingSerializeException;
import graphql.schema.GraphQLScalarType;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * {@code DateTime}: an ISO-8601 date-time with offset, years 0001 to 9999, held as an instant.
 * Responses are in UTC.
 */
final class DateTimeScalar implements Coercing<Instant, String> {
  static final GraphQLScalarType TYPE =
      GraphQLScalarType.newScalar().name("DateTime").coercing(new DateTimeScalar()).build();

  // Range of google.protobuf.Timestamp.
  private static final Instant MIN = Instant.parse("0001-01-01T00:00:00Z");
  private static final Instant MAX = Instant.parse("9999-12-31T23:59:59.999999999Z");

  @Override
  public String serialize(Object value, GraphQLContext context, Locale locale) {
    if (value instanceof Instant instant && inRange(instant)) {
      return instant.toString();
    }
    throw new CoercingSerializeException("invalid DateTime");
  }

  @Override
  public Instant parseValue(Object input, GraphQLContext context, Locale locale) {
    Instant parsed = input instanceof String text ? parse(text) : null;
    if (parsed == null) {
      throw new CoercingParseValueException("invalid DateTime");
    }
    return parsed;
  }

  @Override
  public Instant parseLiteral(
      Value<?> input, CoercedVariables variables, GraphQLContext context, Locale locale) {
    Instant parsed = input instanceof StringValue text ? parse(text.getValue()) : null;
    if (parsed == null) {
      throw new CoercingParseLiteralException("invalid DateTime");
    }
    return parsed;
  }

  private static Instant parse(String text) {
    try {
      Instant instant = OffsetDateTime.parse(text).toInstant();
      return inRange(instant) ? instant : null;
    } catch (DateTimeParseException invalid) {
      return null;
    }
  }

  private static boolean inRange(Instant instant) {
    return !instant.isBefore(MIN) && !instant.isAfter(MAX);
  }
}
