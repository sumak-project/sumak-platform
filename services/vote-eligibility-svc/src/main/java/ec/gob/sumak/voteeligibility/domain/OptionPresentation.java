package ec.gob.sumak.voteeligibility.domain;

/**
 * Presentation content of an option (a program card): Kichwa label, Spanish and Kichwa description,
 * icon token, tint and audio length. Every part is optional; when present it is validated. Texts
 * are administrator content, never voter data. Immutable.
 */
public record OptionPresentation(
    String labelKi,
    String descriptionEs,
    String descriptionKi,
    String icon,
    ProgramTint tint,
    Integer audioSeconds) {
  static final int MAX_DESCRIPTION = 2000;
  static final int MAX_AUDIO_SECONDS = 3600;
  private static final java.util.regex.Pattern ICON =
      java.util.regex.Pattern.compile("[a-z0-9_-]{1,40}");

  /** No presentation content. */
  public static final OptionPresentation NONE =
      new OptionPresentation(null, null, null, null, null, null);

  public OptionPresentation {
    labelKi = optionalText(labelKi, "labelKi", VoteOption.MAX_LABEL);
    descriptionEs = optionalText(descriptionEs, "descriptionEs", MAX_DESCRIPTION);
    descriptionKi = optionalText(descriptionKi, "descriptionKi", MAX_DESCRIPTION);
    if (icon != null && !ICON.matcher(icon).matches()) {
      throw new InvalidVoteProcessException("icon must be 1 to 40 of a-z, 0-9, _ or -");
    }
    if (audioSeconds != null && (audioSeconds < 0 || audioSeconds > MAX_AUDIO_SECONDS)) {
      throw new InvalidVoteProcessException("audioSeconds is out of range");
    }
  }

  static String optionalText(String value, String name, int max) {
    return value == null ? null : Checks.text(value, name, max);
  }
}
