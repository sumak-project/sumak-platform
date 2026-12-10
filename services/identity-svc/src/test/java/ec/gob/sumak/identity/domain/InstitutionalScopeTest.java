package ec.gob.sumak.identity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class InstitutionalScopeTest {

  @Test
  void parsesGlobalAndReferencedScopesAndRoundTripsTheText() {
    assertThat(InstitutionalScope.parse("GLOBAL"))
        .isEqualTo(new InstitutionalScope("GLOBAL", "GLOBAL"));
    assertThat(InstitutionalScope.parse("GEO:ec-17"))
        .isEqualTo(new InstitutionalScope("GEO", "ec-17"));
    assertThat(InstitutionalScope.parse("BUDG:2026:line-1"))
        .isEqualTo(new InstitutionalScope("BUDG", "2026:line-1"));
    for (String text : List.of("GLOBAL", "GEO:ec-17", "BUDG:2026:line-1", "WORKS:w 1")) {
      assertThat(InstitutionalScope.parse(text).text()).isEqualTo(text);
    }
    assertThat(InstitutionalScope.format("GLOBAL", "anything")).isEqualTo("GLOBAL");
  }

  @Test
  void acceptsAtMost120Characters() {
    String longest = "GEO:" + "a".repeat(116);

    assertThat(InstitutionalScope.parse(longest).text()).hasSize(120);
    assertThatThrownBy(() -> InstitutionalScope.parse(longest + "a"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsUnknownBlankAndPaddedScopes() {
    for (String text :
        List.of(
            "",
            "global",
            "GLOBAL ",
            "GLOBAL:x",
            "GEO",
            "GEO:",
            "GEO: ",
            "GEO: a",
            "GEO:a ",
            "geo:a",
            " GEO:a",
            "CITY:a",
            ":a")) {
      assertThatThrownBy(() -> InstitutionalScope.parse(text))
          .as("'" + text + "'")
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> InstitutionalScope.parse(null))
        .isInstanceOf(NullPointerException.class);
  }

  @org.junit.jupiter.api.Test
  void rejectsDelimiterAndControlCharactersInReferences() {
    for (String text : new String[] {"GEO:a|b", "GEO:a\nb", "GEO:a\u0000b"}) {
      org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
          .isThrownBy(() -> ec.gob.sumak.identity.domain.InstitutionalScope.parse(text));
    }
  }
}
