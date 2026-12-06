package ec.gob.sumak.observability;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;

/**
 * Reusable ArchUnit guards for ADR-0008. Services: {@code @ArchTest static final ArchRule r =
 * ObservabilityArchRules.NO_VENDOR_TELEMETRY_SDKS;}. Not applied to this library or the Collector
 * configuration, which legitimately own the OTLP exporter.
 */
public final class ObservabilityArchRules {
  public static final ArchRule NO_VENDOR_TELEMETRY_SDKS =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "com.amazonaws.xray..",
              "com.amazonaws.services.xray..",
              "com.amazonaws.services.cloudwatch..",
              "com.amazonaws.services.logs..",
              "software.amazon.awssdk.services.xray..",
              "software.amazon.awssdk.services.cloudwatch..",
              "software.amazon.awssdk.services.cloudwatchlogs..",
              "io.awspring.cloud.cloudwatch..",
              "com.github.loki4j..",
              "com.grafana..",
              "io.grafana..")
          .because(
              "services speak only OTLP to the Collector; backends are Collector configuration"
                  + " (ADR-0008)");

  public static final ArchRule NO_DIRECT_OTEL_EXPORTERS =
      noClasses()
          .should()
          .dependOnClassesThat()
          .resideInAPackage("io.opentelemetry.exporter..")
          .because("exporters are created only by sumak-observability (ADR-0008)");

  private ObservabilityArchRules() {}
}
