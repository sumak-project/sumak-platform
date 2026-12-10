package ec.gob.sumak.observability;

import ec.gob.sumak.logging.LogSanitizer;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.AttributeType;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.common.InstrumentationLibraryInfo;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Last line of defence before export: sanitizes span name, status description, attributes and event
 * attributes with {@link SpanSanitizer}. Exception messages and stack traces are masked entirely
 * (exceptions are recorded by class name only, ADR-0008).
 */
final class SanitizingSpanExporter implements SpanExporter {
  private static final Set<String> MASKED_KEYS =
      Set.of("exception.message", "exception.stacktrace");

  private final SpanExporter delegate;

  SanitizingSpanExporter(SpanExporter delegate) {
    this.delegate = delegate;
  }

  @Override
  public CompletableResultCode export(Collection<SpanData> spans) {
    List<SpanData> clean = new ArrayList<>(spans.size());
    for (SpanData span : spans) {
      clean.add(new Sanitized(span));
    }
    return delegate.export(clean);
  }

  @Override
  public CompletableResultCode flush() {
    return delegate.flush();
  }

  @Override
  public CompletableResultCode shutdown() {
    return delegate.shutdown();
  }

  @SuppressWarnings("unchecked")
  static Attributes sanitize(Attributes in) {
    AttributesBuilder out = Attributes.builder();
    in.forEach(
        (key, value) -> {
          if (key.getType() == AttributeType.STRING) {
            String v = (String) value;
            out.put(
                (AttributeKey<String>) key,
                MASKED_KEYS.contains(key.getKey())
                    ? LogSanitizer.MASK
                    : SpanSanitizer.sanitizeValue(key.getKey(), v));
          } else if (key.getType() == AttributeType.STRING_ARRAY) {
            List<String> cleaned = new ArrayList<>();
            for (String v : (List<String>) value) {
              cleaned.add(SpanSanitizer.sanitizeValue(key.getKey(), v));
            }
            out.put((AttributeKey<List<String>>) key, cleaned);
          } else if (!SpanSanitizer.isSensitiveKey(key.getKey())) {
            putUnchecked(out, key, value);
          }
        });
    return out.build();
  }

  @SuppressWarnings("unchecked")
  private static <T> void putUnchecked(AttributesBuilder out, AttributeKey<T> key, Object value) {
    out.put(key, (T) value);
  }

  @SuppressWarnings("deprecation")
  private static final class Sanitized implements SpanData {
    private final SpanData d;

    Sanitized(SpanData d) {
      this.d = d;
    }

    @Override
    public String getName() {
      return SpanSanitizer.sanitizeName(d.getName());
    }

    @Override
    public SpanKind getKind() {
      return d.getKind();
    }

    @Override
    public SpanContext getSpanContext() {
      return d.getSpanContext();
    }

    @Override
    public SpanContext getParentSpanContext() {
      return d.getParentSpanContext();
    }

    @Override
    public StatusData getStatus() {
      StatusData s = d.getStatus();
      String description = s.getDescription();
      return description.isEmpty()
          ? s
          : StatusData.create(s.getStatusCode(), LogSanitizer.sanitize(description));
    }

    @Override
    public long getStartEpochNanos() {
      return d.getStartEpochNanos();
    }

    @Override
    public Attributes getAttributes() {
      return sanitize(d.getAttributes());
    }

    @Override
    public List<EventData> getEvents() {
      List<EventData> events = new ArrayList<>();
      for (EventData e : d.getEvents()) {
        events.add(
            EventData.create(
                e.getEpochNanos(),
                SpanSanitizer.sanitizeName(e.getName()),
                sanitize(e.getAttributes()),
                e.getTotalAttributeCount()));
      }
      return events;
    }

    @Override
    public List<LinkData> getLinks() {
      return d.getLinks();
    }

    @Override
    public long getEndEpochNanos() {
      return d.getEndEpochNanos();
    }

    @Override
    public boolean hasEnded() {
      return d.hasEnded();
    }

    @Override
    public int getTotalRecordedEvents() {
      return d.getTotalRecordedEvents();
    }

    @Override
    public int getTotalRecordedLinks() {
      return d.getTotalRecordedLinks();
    }

    @Override
    public int getTotalAttributeCount() {
      return d.getTotalAttributeCount();
    }

    @Override
    public InstrumentationLibraryInfo getInstrumentationLibraryInfo() {
      return d.getInstrumentationLibraryInfo();
    }

    @Override
    public InstrumentationScopeInfo getInstrumentationScopeInfo() {
      return d.getInstrumentationScopeInfo();
    }

    @Override
    public Resource getResource() {
      return d.getResource();
    }
  }
}
