package ec.gob.sumak.engagement.domain;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Everything an administrator writes for an article. Validated on construction. */
public record NewsContent(
    LocalizedText tag,
    String icon,
    LocalizedText title,
    LocalizedText excerpt,
    LocalizedText author,
    List<NewsBlock> blocks) {
  public static final int MAX_BLOCKS = 60;
  private static final Pattern ICON = Pattern.compile("[a-z0-9-]{1,40}");

  public NewsContent {
    Objects.requireNonNull(tag, "tag").bounded("tag", 60);
    Objects.requireNonNull(icon, "icon");
    if (!ICON.matcher(icon).matches()) {
      throw new InvalidContentException("icon must be lowercase letters, digits or hyphen");
    }
    Objects.requireNonNull(title, "title").bounded("title", 220);
    Objects.requireNonNull(excerpt, "excerpt").bounded("excerpt", 500);
    Objects.requireNonNull(author, "author").bounded("author", 120);
    Objects.requireNonNull(blocks, "blocks");
    if (blocks.size() > MAX_BLOCKS) {
      throw new InvalidContentException("more than " + MAX_BLOCKS + " blocks");
    }
    blocks = List.copyOf(blocks);
  }
}
