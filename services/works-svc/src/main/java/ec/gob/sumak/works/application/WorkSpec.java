package ec.gob.sumak.works.application;

import ec.gob.sumak.works.domain.WorkProfile;
import java.util.Objects;
import java.util.UUID;

/** The editable content of a work as entered by an administrator. */
public record WorkSpec(String title, String titleKi, UUID parishRef, WorkProfile profile) {
  public WorkSpec {
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(parishRef, "parishRef");
    Objects.requireNonNull(profile, "profile");
  }
}
