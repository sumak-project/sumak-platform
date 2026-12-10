package ec.gob.sumak.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.logs.OtlpGrpcLogRecordExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.export.BatchLogRecordProcessor;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SdkTracerProviderBuilder;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entry point: builds the OpenTelemetry instance for a service. In {@link ObservabilityMode#URNA}
 * it returns the OpenTelemetry no-op (no SDK, no exporter, no sampler, no context propagation).
 * Otherwise spans go only to the OTLP endpoint of a Collector; backends are Collector business.
 */
public final class SumakObservability implements AutoCloseable {
  public static final AttributeKey<String> SERVICE_NAME = AttributeKey.stringKey("service.name");
  public static final AttributeKey<String> SERVICE_VERSION =
      AttributeKey.stringKey("service.version");
  public static final AttributeKey<String> DEPLOYMENT_ENVIRONMENT =
      AttributeKey.stringKey("deployment.environment");

  private static final Logger LOG = LoggerFactory.getLogger(SumakObservability.class);
  private static final Duration EXPORT_TIMEOUT = Duration.ofSeconds(5);

  private final ObservabilityConfig config;
  private final OpenTelemetry openTelemetry;
  private final OpenTelemetrySdk sdk;
  private final boolean exporterConfigured;

  private SumakObservability(
      ObservabilityConfig config,
      OpenTelemetry openTelemetry,
      OpenTelemetrySdk sdk,
      boolean exporterConfigured) {
    this.config = config;
    this.openTelemetry = openTelemetry;
    this.sdk = sdk;
    this.exporterConfigured = exporterConfigured;
  }

  public static SumakObservability create(ObservabilityConfig config) {
    return create(config, null);
  }

  /** {@code exporterOverride} is for tests (in-memory exporter); null builds the OTLP exporter. */
  static SumakObservability create(ObservabilityConfig config, SpanExporter exporterOverride) {
    return create(config, exporterOverride, null);
  }

  static SumakObservability create(
      ObservabilityConfig config,
      SpanExporter exporterOverride,
      LogRecordExporter logExporterOverride) {
    if (config.isUrna()) {
      LOG.atInfo()
          .addKeyValue("operation", "observability_init")
          .log("Urna mode: OpenTelemetry is a no-op (no spans, exporter or propagation)");
      return new SumakObservability(config, OpenTelemetry.noop(), null, false);
    }
    SpanExporter exporter = exporterOverride != null ? exporterOverride : buildOtlp(config);
    SdkTracerProviderBuilder provider =
        SdkTracerProvider.builder()
            .setResource(resource(config))
            .setSampler(
                new LoggingSampler(
                    Sampler.parentBased(Sampler.traceIdRatioBased(config.samplingRatio()))))
            .addSpanProcessor(new CorrelationSpanProcessor());
    if (exporter != null) {
      // Bounded queue (default 2048): overflow drops spans instead of blocking callers.
      provider.addSpanProcessor(
          BatchSpanProcessor.builder(new SanitizingSpanExporter(new LoggingSpanExporter(exporter)))
              .setExporterTimeout(EXPORT_TIMEOUT)
              .build());
    }
    var sdkBuilder =
        OpenTelemetrySdk.builder()
            .setTracerProvider(provider.build())
            .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()));
    LogRecordExporter logExporter =
        logExporterOverride != null ? logExporterOverride : buildOtlpLogs(config);
    if (logExporter != null) {
      sdkBuilder.setLoggerProvider(
          SdkLoggerProvider.builder()
              .setResource(resource(config))
              .addLogRecordProcessor(
                  BatchLogRecordProcessor.builder(new SanitizingLogRecordExporter(logExporter))
                      .setExporterTimeout(EXPORT_TIMEOUT)
                      .build())
              .build());
    }
    OpenTelemetrySdk sdk = sdkBuilder.build();
    if (logExporter != null) {
      // Connects the logback OpenTelemetryAppender declared in logback.xml to this SDK.
      OpenTelemetryAppender.install(sdk);
    }
    LOG.atInfo()
        .addKeyValue("operation", "observability_init")
        .log(
            "OpenTelemetry started: samplingRatio={} exporter={} logExporter={}",
            config.samplingRatio(),
            exporter != null,
            logExporter != null);
    return new SumakObservability(config, sdk, sdk, exporter != null);
  }

  static Resource resource(ObservabilityConfig config) {
    return Resource.getDefault()
        .merge(
            Resource.builder()
                .put(SERVICE_NAME, config.serviceName())
                .put(SERVICE_VERSION, config.serviceVersion())
                .put(DEPLOYMENT_ENVIRONMENT, config.environment())
                .build());
  }

  private static SpanExporter buildOtlp(ObservabilityConfig config) {
    String endpoint = config.otlpEndpoint();
    if (endpoint == null) {
      return null;
    }
    if (config.otlpProtocol().equals("http/protobuf")) {
      String url = endpoint.endsWith("/v1/traces") ? endpoint : stripSlash(endpoint) + "/v1/traces";
      return OtlpHttpSpanExporter.builder().setEndpoint(url).setTimeout(EXPORT_TIMEOUT).build();
    }
    return OtlpGrpcSpanExporter.builder().setEndpoint(endpoint).setTimeout(EXPORT_TIMEOUT).build();
  }

  private static LogRecordExporter buildOtlpLogs(ObservabilityConfig config) {
    String endpoint = config.otlpEndpoint();
    if (endpoint == null) {
      return null;
    }
    if (config.otlpProtocol().equals("http/protobuf")) {
      String url = endpoint.endsWith("/v1/logs") ? endpoint : stripSlash(endpoint) + "/v1/logs";
      return OtlpHttpLogRecordExporter.builder()
          .setEndpoint(url)
          .setTimeout(EXPORT_TIMEOUT)
          .build();
    }
    return OtlpGrpcLogRecordExporter.builder()
        .setEndpoint(endpoint)
        .setTimeout(EXPORT_TIMEOUT)
        .build();
  }

  private static String stripSlash(String s) {
    return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
  }

  public OpenTelemetry openTelemetry() {
    return openTelemetry;
  }

  public Tracer tracer() {
    return openTelemetry.getTracer("ec.gob.sumak." + config.serviceName());
  }

  public ObservabilityConfig config() {
    return config;
  }

  public boolean isNoop() {
    return config.isUrna();
  }

  public boolean hasExporter() {
    return exporterConfigured;
  }

  /** MDC scope for the given span; in urna mode nothing is ever written. */
  public TraceMdc.Scope mdcScope(Span span) {
    return TraceMdc.open(config.isUrna() ? null : span);
  }

  /** Forces pending spans out (jobs and functions call this before exiting). */
  public void flush() {
    if (sdk != null) {
      sdk.getSdkTracerProvider()
          .forceFlush()
          .join(EXPORT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
      sdk.getSdkLoggerProvider()
          .forceFlush()
          .join(EXPORT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    }
  }

  @Override
  public void close() {
    if (sdk != null) {
      LOG.atInfo().addKeyValue("operation", "observability_shutdown").log("Flushing and closing");
      sdk.close();
    }
  }
}
