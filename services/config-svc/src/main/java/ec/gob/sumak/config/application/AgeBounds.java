package ec.gob.sumak.config.application;

/**
 * Inclusive range accepted for every age threshold. The values are demo configuration: no approved
 * policy defines them.
 */
public record AgeBounds(int min, int max) {
  public AgeBounds {
    if (min < 0 || max < min) {
      throw new IllegalArgumentException("age bounds need 0 <= min <= max");
    }
  }

  boolean contains(long age) {
    return age >= min && age <= max;
  }
}
