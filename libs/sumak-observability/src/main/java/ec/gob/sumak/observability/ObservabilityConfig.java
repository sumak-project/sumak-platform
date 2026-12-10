package ec.gob.sumak.observability;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Immutable observability configuration read from the environment. Defaults are safe: no endpoint
 * means no exporter, sampling is 100% (user decision 2026-12-06, revisited in SCRUM-194), and any
 * unrecognised mode fails closed to the urna no-op.
 */
public record ObservabilityConfig(
    String serviceName,
    String serviceVersion,
    String environment,
    String otlpEndpoint,
    String otlpProtocol,
    double samplingRatio,
    ObservabilityMode mode) {

  public static final String ENV_SERVICE_NAME = "OTEL_SERVICE_NAME";
  public static final String ENV_VERSION = "APP_VERSION";
  public static final String ENV_ENVIRONMENT = "SUMAK_ENV";
  public static final String ENV_ENVIRONMENT_ALIAS = "SUMAK_ENVIRONMENT";
  public static final String ENV_ENDPOINT = "OTEL_EXPORTER_OTLP_ENDPOINT";
  public static final String ENV_PROTOCOL = "OTEL_EXPORTER_OTLP_PROTOCOL";
  public static final String ENV_SAMPLER_ARG = "OTEL_TRACES_SAMPLER_ARG";
  public static final String ENV_MODE = "SUMAK_OBSERVABILITY_MODE";

  public static final String DEFAULT_ENVIRONMENT = "dev";
  public static final String DEFAULT_VERSION = "unknown";
  public static final String DEFAULT_SERVICE_NAME = "unknown-service";
  public static final double DEFAULT_SAMPLING_RATIO = 1.0d;

  private static final Logger LOG = LoggerFactory.getLogger(ObservabilityConfig.class);
  private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9._-]{1,64}");

  public static ObservabilityConfig fromSystemEnv(String defaultServiceName) {
    return fromEnv(System.getenv(), defaultServiceName);
  }

  public static ObservabilityConfig fromEnv(Map<String, String> env, String defaultServiceName) {
    String service = token(env.get(ENV_SERVICE_NAME), defaultServiceName, "service.name");
    String version = token(env.get(ENV_VERSION), DEFAULT_VERSION, "service.version");
    String rawEnv = firstNonBlank(env.get(ENV_ENVIRONMENT), env.get(ENV_ENVIRONMENT_ALIAS));
    String environment =
        token(rawEnv == null ? null : rawEnv.toLowerCase(Locale.ROOT), DEFAULT_ENVIRONMENT, "env");
    ObservabilityMode mode = parseMode(env.get(ENV_MODE));
    double ratio = parseRatio(env.get(ENV_SAMPLER_ARG));
    String endpoint = validateEndpoint(env.get(ENV_ENDPOINT));
    String protocol = parseProtocol(env.get(ENV_PROTOCOL));
    ObservabilityConfig config =
        new ObservabilityConfig(service, version, environment, endpoint, protocol, ratio, mode);
    LOG.atInfo()
        .addKeyValue("operation", "observability_config")
        .log(
            "Observability configured: mode={} service={} environment={} samplingRatio={} exporter={}",
            mode,
            service,
            environment,
            ratio,
            endpoint == null ? "none" : "otlp");
    return config;
  }

  /** Builder-style switch for the ballot box; independent of environment variables. */
  public ObservabilityConfig asUrna() {
    return new ObservabilityConfig(
        serviceName,
        serviceVersion,
        environment,
        otlpEndpoint,
        otlpProtocol,
        samplingRatio,
        ObservabilityMode.URNA);
  }

  public boolean isUrna() {
    return mode == ObservabilityMode.URNA;
  }

  /** Blank means default 1.0; invalid, NaN or out-of-range values log WARN and use the default. */
  public static double parseRatio(String raw) {
    if (raw == null || raw.isBlank()) {
      return DEFAULT_SAMPLING_RATIO;
    }
    try {
      double value = Double.parseDouble(raw.trim());
      if (Double.isNaN(value) || value < 0.0d || value > 1.0d) {
        LOG.atWarn()
            .addKeyValue("operation", "parse_sampling_ratio")
            .log("Sampling ratio out of range [0,1]; using default {}", DEFAULT_SAMPLING_RATIO);
        return DEFAULT_SAMPLING_RATIO;
      }
      return value;
    } catch (NumberFormatException e) {
      LOG.atWarn()
          .addKeyValue("operation", "parse_sampling_ratio")
          .log("Sampling ratio is not a number; using default {}", DEFAULT_SAMPLING_RATIO);
      return DEFAULT_SAMPLING_RATIO;
    }
  }

  /** Fails closed: an unknown mode becomes URNA (no telemetry) rather than leaking correlation. */
  static ObservabilityMode parseMode(String raw) {
    if (raw == null || raw.isBlank()) {
      return ObservabilityMode.STANDARD;
    }
    String value = raw.trim().toLowerCase(Locale.ROOT);
    if (value.equals("standard")) {
      return ObservabilityMode.STANDARD;
    }
    if (value.equals("urna")) {
      return ObservabilityMode.URNA;
    }
    LOG.atWarn()
        .addKeyValue("operation", "parse_mode")
        .log("Unknown observability mode; failing closed to the urna no-op");
    return ObservabilityMode.URNA;
  }

  static String parseProtocol(String raw) {
    if (raw == null || raw.isBlank() || raw.trim().equalsIgnoreCase("grpc")) {
      return "grpc";
    }
    if (raw.trim().equalsIgnoreCase("http/protobuf")) {
      return "http/protobuf";
    }
    LOG.atWarn()
        .addKeyValue("operation", "parse_protocol")
        .log("Unsupported OTLP protocol; using grpc");
    return "grpc";
  }

  /** Accepts only http(s) URLs without credentials; anything else disables the exporter. */
  static String validateEndpoint(String raw) {
    if (raw == null || raw.isBlank()) {
      LOG.atInfo()
          .addKeyValue("operation", "validate_endpoint")
          .log("No OTLP endpoint configured; spans are created but not exported");
      return null;
    }
    try {
      URI uri = URI.create(raw.trim());
      String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      boolean ok =
          (scheme.equals("http") || scheme.equals("https"))
              && uri.getHost() != null
              && uri.getUserInfo() == null
              && uri.getQuery() == null
              && uri.getFragment() == null;
      if (ok) {
        return uri.toString();
      }
    } catch (IllegalArgumentException e) {
      LOG.atDebug()
          .addKeyValue("operation", "validate_endpoint")
          .log("OTLP endpoint is not a URI: {}", e.getClass().getSimpleName());
    }
    LOG.atWarn()
        .addKeyValue("operation", "validate_endpoint")
        .log("Invalid OTLP endpoint (need http(s) URL without credentials); exporter disabled");
    return null;
  }

  private static String token(String raw, String fallback, String what) {
    if (raw == null || raw.isBlank()) {
      return fallback;
    }
    String value = raw.trim();
    if (SAFE_TOKEN.matcher(value).matches()) {
      return value;
    }
    LOG.atWarn()
        .addKeyValue("operation", "resource_attribute")
        .log("Invalid value for {}; using default {}", what, fallback);
    return fallback;
  }

  private static String firstNonBlank(String a, String b) {
    if (a != null && !a.isBlank()) {
      return a;
    }
    return b != null && !b.isBlank() ? b : null;
  }
}
