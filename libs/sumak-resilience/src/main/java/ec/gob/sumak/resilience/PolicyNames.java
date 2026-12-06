package ec.gob.sumak.resilience;

import java.util.regex.Pattern;

/** Policy names become log fields and metric labels: short, safe and low cardinality. */
final class PolicyNames {
  private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

  private PolicyNames() {}

  static String require(String name) {
    if (name == null || !SAFE.matcher(name).matches()) {
      throw new IllegalArgumentException("policy name must match [A-Za-z0-9._-]{1,64}");
    }
    return name;
  }
}
