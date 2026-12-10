package ec.gob.sumak.config.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ParameterValueTest {

  @Test
  void eachValueReportsItsType() {
    assertThat(new ParameterValue.IntegerValue(1).type()).isEqualTo(ParameterValueType.INTEGER);
    assertThat(new ParameterValue.DecimalValue(BigDecimal.ONE).type())
        .isEqualTo(ParameterValueType.DECIMAL);
    assertThat(new ParameterValue.BooleanValue(true).type()).isEqualTo(ParameterValueType.BOOLEAN);
    assertThat(new ParameterValue.TextValue("a").type()).isEqualTo(ParameterValueType.STRING);
    assertThat(new ParameterValue.IntegerSetValue(Map.of("a", 1L)).type())
        .isEqualTo(ParameterValueType.INTEGER_SET);
  }

  @Test
  void integersAndBooleansEncodeAsJsonLiterals() {
    assertThat(new ParameterValue.IntegerValue(Long.MIN_VALUE).toJson())
        .isEqualTo("-9223372036854775808");
    assertThat(new ParameterValue.BooleanValue(false).toJson()).isEqualTo("false");
    assertThat(new ParameterValue.BooleanValue(true).toJson()).isEqualTo("true");
  }

  @ParameterizedTest
  @CsvSource({
    "10.500, 10.5",
    "100, 100",
    "1E+3, 1000",
    "100.00, 100",
    "0.000, 0",
    "-0.10, -0.1",
    "1E-7, 0.0000001"
  })
  void decimalsAreNormalized(String input, String canonical) {
    var value = new ParameterValue.DecimalValue(new BigDecimal(input));

    assertThat(value.toJson()).isEqualTo(canonical);
    assertThat(value).isEqualTo(new ParameterValue.DecimalValue(new BigDecimal(canonical)));
  }

  @Test
  void textIsEscapedAsJson() {
    var value = new ParameterValue.TextValue("q\"b\\s/\n\t\u0001\u001f");

    assertThat(value.toJson()).isEqualTo("\"q\\\"b\\\\s/\\u000a\\u0009\\u0001\\u001f\"");
  }

  @Test
  void textKeepsNonAsciiAndPairedSurrogates() {
    var text = "señal 🗳  ";

    assertThat(new ParameterValue.TextValue(text).toJson()).isEqualTo("\"" + text + "\"");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "a\u0000b", "a\uD800", "\uDC00a", "\uDC00\uD800"})
  void invalidTextIsRejected(String text) {
    assertThatThrownBy(() -> new ParameterValue.TextValue(text))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void missingValuesAreRejected() {
    assertThatThrownBy(() -> new ParameterValue.TextValue(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ParameterValue.DecimalValue(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ParameterValue.IntegerSetValue(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void integerSetIsOrderedByNameWhateverTheInputOrder() {
    var input = new LinkedHashMap<String, Long>();
    input.put("voting", 16L);
    input.put("access", 14L);
    input.put("Report", -1L);

    var value = new ParameterValue.IntegerSetValue(input);

    assertThat(value.toJson()).isEqualTo("{\"Report\":-1,\"access\":14,\"voting\":16}");
    assertThat(value.values().keySet()).containsExactly("Report", "access", "voting");
  }

  @Test
  void integerSetIsAnImmutableCopy() {
    var input = new HashMap<String, Long>();
    input.put("access", 14L);
    var value = new ParameterValue.IntegerSetValue(input);

    input.put("voting", 16L);

    assertThat(value.values()).containsOnlyKeys("access");
    assertThatThrownBy(() -> value.values().put("voting", 16L))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "1a", "a-b", "a_b", "a\"b", "ñ"})
  void integerSetRejectsInvalidNames(String name) {
    assertThatThrownBy(() -> new ParameterValue.IntegerSetValue(Map.of(name, 1L)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void integerSetRejectsEmptyAndNullEntries() {
    var nullName = new HashMap<String, Long>();
    nullName.put(null, 1L);
    var nullNumber = new HashMap<String, Long>();
    nullNumber.put("access", null);

    for (Map<String, Long> invalid :
        java.util.List.of(Map.<String, Long>of(), nullName, nullNumber)) {
      assertThatThrownBy(() -> new ParameterValue.IntegerSetValue(invalid))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }
}
