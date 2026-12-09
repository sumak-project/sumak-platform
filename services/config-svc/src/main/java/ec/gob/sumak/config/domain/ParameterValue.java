package ec.gob.sumak.config.domain;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A typed, validated parameter value with one canonical JSON form. Never holds secrets. */
public sealed interface ParameterValue {

  ParameterValueType type();

  /** Canonical JSON encoding: equal values always encode identically. */
  String toJson();

  record IntegerValue(long value) implements ParameterValue {
    @Override
    public ParameterValueType type() {
      return ParameterValueType.INTEGER;
    }

    @Override
    public String toJson() {
      return Long.toString(value);
    }
  }

  record DecimalValue(BigDecimal value) implements ParameterValue {
    public DecimalValue {
      Objects.requireNonNull(value, "value");
      value = new BigDecimal(value.stripTrailingZeros().toPlainString());
    }

    @Override
    public ParameterValueType type() {
      return ParameterValueType.DECIMAL;
    }

    @Override
    public String toJson() {
      return value.toPlainString();
    }
  }

  record BooleanValue(boolean value) implements ParameterValue {
    @Override
    public ParameterValueType type() {
      return ParameterValueType.BOOLEAN;
    }

    @Override
    public String toJson() {
      return Boolean.toString(value);
    }
  }

  record TextValue(String value) implements ParameterValue {
    public TextValue {
      Objects.requireNonNull(value, "value");
      if (value.isBlank() || value.indexOf(0) >= 0) {
        throw new IllegalArgumentException("text value must not be blank or contain NUL");
      }
      // UTF-8 encoding would silently replace these, altering the stored value and its digest.
      if (value
          .codePoints()
          .anyMatch(c -> c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)) {
        throw new IllegalArgumentException("text value must not contain unpaired surrogates");
      }
    }

    @Override
    public ParameterValueType type() {
      return ParameterValueType.STRING;
    }

    @Override
    public String toJson() {
      var json = new StringBuilder("\"");
      for (char c : value.toCharArray()) {
        if (c == '"' || c == '\\') {
          json.append('\\').append(c);
        } else if (c < 0x20) {
          json.append(String.format("\\u%04x", (int) c));
        } else {
          json.append(c);
        }
      }
      return json.append('"').toString();
    }
  }

  /** Named integers published together under one version, such as a set of age thresholds. */
  record IntegerSetValue(Map<String, Long> values) implements ParameterValue {
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9]*");

    public IntegerSetValue {
      Objects.requireNonNull(values, "values");
      SortedMap<String, Long> sorted = new TreeMap<>();
      values.forEach(
          (name, number) -> {
            if (name == null || !NAME.matcher(name).matches() || number == null) {
              throw new IllegalArgumentException("integer set entries need a name and a value");
            }
            sorted.put(name, number);
          });
      if (sorted.isEmpty()) {
        throw new IllegalArgumentException("integer set must not be empty");
      }
      values = Collections.unmodifiableSortedMap(sorted);
    }

    @Override
    public ParameterValueType type() {
      return ParameterValueType.INTEGER_SET;
    }

    @Override
    public String toJson() {
      return values.entrySet().stream()
          .map(entry -> "\"" + entry.getKey() + "\":" + entry.getValue())
          .collect(Collectors.joining(",", "{", "}"));
    }
  }
}
