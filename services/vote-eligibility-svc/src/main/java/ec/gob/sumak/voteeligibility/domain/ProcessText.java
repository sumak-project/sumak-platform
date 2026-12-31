package ec.gob.sumak.voteeligibility.domain;

/**
 * Optional presentation text of a vote process shown by the citizen app: Kichwa title and the
 * Spanish and Kichwa descriptions. Administrator content, never voter data. Immutable.
 */
public record ProcessText(String titleKi, String descriptionEs, String descriptionKi) {
  /** No presentation text. */
  public static final ProcessText NONE = new ProcessText(null, null, null);

  public ProcessText {
    titleKi = OptionPresentation.optionalText(titleKi, "titleKi", VoteProcess.MAX_TITLE);
    descriptionEs =
        OptionPresentation.optionalText(
            descriptionEs, "descriptionEs", OptionPresentation.MAX_DESCRIPTION);
    descriptionKi =
        OptionPresentation.optionalText(
            descriptionKi, "descriptionKi", OptionPresentation.MAX_DESCRIPTION);
  }
}
