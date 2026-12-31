package ec.gob.sumak.engagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class NewsContentTest {
  private static NewsContent with(String icon, String title, List<NewsBlock> blocks) {
    return new NewsContent(
        new LocalizedText("OBRAS", null),
        icon,
        new LocalizedText(title, null),
        new LocalizedText("Resumen", null),
        new LocalizedText("Direccion", null),
        blocks);
  }

  private static final List<NewsBlock> ONE =
      List.of(new NewsBlock(BlockKind.PARAGRAPH, new LocalizedText("x", null)));

  @Test
  void blankKichwaBecomesAbsent() {
    assertThat(new LocalizedText("es", "  ").ki()).isNull();
  }

  @Test
  void spanishIsRequired() {
    assertThatThrownBy(() -> with("drop", " ", ONE)).isInstanceOf(InvalidContentException.class);
  }

  @Test
  void textsAreBounded() {
    assertThatThrownBy(() -> with("drop", "x".repeat(221), ONE))
        .isInstanceOf(InvalidContentException.class);
  }

  @Test
  void iconMustBeASafeName() {
    assertThatThrownBy(() -> with("Drop<script>", "T", ONE))
        .isInstanceOf(InvalidContentException.class);
  }

  @Test
  void blocksAreBoundedAndNeverNull() {
    var tooMany = Collections.nCopies(61, ONE.get(0));
    assertThatThrownBy(() -> with("drop", "T", tooMany))
        .isInstanceOf(InvalidContentException.class);
    assertThatThrownBy(() -> with("drop", "T", null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void blockKindsAreParsedFromTheWireNames() {
    assertThat(BlockKind.parse("bullet")).isEqualTo(BlockKind.BULLET);
    assertThatThrownBy(() -> BlockKind.parse("image")).isInstanceOf(InvalidContentException.class);
  }
}
