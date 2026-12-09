package ec.gob.sumak.gateway.logging;

import ec.gob.sumak.gateway.telemetry.GatewayTelemetry;
import ec.gob.sumak.logging.CorrelationId;
import ec.gob.sumak.observability.TraceMdc;
import io.opentelemetry.api.trace.Span;
import org.slf4j.Logger;
import org.slf4j.event.Level;
import org.springframework.web.server.ServerWebExchange;

/**
 * Logging helper for reactive code, where the MDC does not follow the request across threads. The
 * correlation id lives in an exchange attribute and is placed in the MDC only around each log call.
 * Callers pass fixed codes and numbers, never request data.
 */
public final class GatewayLogs {
  /** Exchange attribute holding the resolved {@code x-correlation-id}. */
  public static final String CORRELATION_ATTRIBUTE = GatewayLogs.class.getName() + ".CORRELATION";

  /** Set when an error was already logged at ERROR for this exchange. */
  public static final String FAILURE_LOGGED_ATTRIBUTE = GatewayLogs.class.getName() + ".FAILURE";

  private GatewayLogs() {}

  /** The id of this request, or null before the entry filter ran. */
  public static String correlationId(ServerWebExchange exchange) {
    return exchange.getAttribute(CORRELATION_ATTRIBUTE);
  }

  /**
   * Logs one event with the exchange's correlation id.
   *
   * @param operation fixed operation name, or null
   * @param errorCode fixed error code, or null
   * @param durationMs elapsed milliseconds, or null
   */
  public static void log(
      Logger logger,
      Level level,
      ServerWebExchange exchange,
      String operation,
      String errorCode,
      Long durationMs,
      String message,
      Object... arguments) {
    log(
        logger,
        level,
        correlationId(exchange),
        exchange.getAttribute(GatewayTelemetry.SERVER_SPAN_ATTRIBUTE),
        operation,
        errorCode,
        durationMs,
        message,
        arguments);
  }

  /** Same as above for code that holds only the id (callbacks of asynchronous work). */
  public static void log(
      Logger logger,
      Level level,
      String correlationId,
      String operation,
      String errorCode,
      Long durationMs,
      String message,
      Object... arguments) {
    log(logger, level, correlationId, null, operation, errorCode, durationMs, message, arguments);
  }

  /** Full form: also places {@code trace_id} and {@code span_id} of {@code span} in the MDC. */
  public static void log(
      Logger logger,
      Level level,
      String correlationId,
      Span span,
      String operation,
      String errorCode,
      Long durationMs,
      String message,
      Object... arguments) {
    if (!logger.isEnabledForLevel(level)) {
      return;
    }
    try (var scope = CorrelationId.open(correlationId);
        var trace = TraceMdc.open(span)) {
      var event = logger.atLevel(level);
      if (operation != null) {
        event = event.addKeyValue("operation", operation);
      }
      if (errorCode != null) {
        event = event.addKeyValue("error_code", errorCode);
      }
      if (durationMs != null) {
        event = event.addKeyValue("duration_ms", durationMs);
      }
      event.log(message, arguments);
    }
  }
}
