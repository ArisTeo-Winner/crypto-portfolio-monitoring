package com.mx.cryptomonitor.terminology.domain.model;

import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Versión semver del paquete de términos (FDR-02): major = forma del JSON, minor, patch. */
public record SemanticVersion(int major, int minor, int patch)
    implements Comparable<SemanticVersion> {

  public static final SemanticVersion NONE = new SemanticVersion(0, 0, 0);

  private static final Pattern SEMVER = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)$");
  private static final Comparator<SemanticVersion> ORDER =
      Comparator.comparingInt(SemanticVersion::major)
          .thenComparingInt(SemanticVersion::minor)
          .thenComparingInt(SemanticVersion::patch);

  public static SemanticVersion parse(String value) {
    Matcher matcher = SEMVER.matcher(value == null ? "" : value);
    if (!matcher.matches()) {
      throw new IllegalArgumentException("Versión semver inválida: " + value);
    }
    return new SemanticVersion(
        Integer.parseInt(matcher.group(1)),
        Integer.parseInt(matcher.group(2)),
        Integer.parseInt(matcher.group(3)));
  }

  @Override
  public int compareTo(SemanticVersion other) {
    return ORDER.compare(this, other);
  }

  @Override
  public String toString() {
    return major + "." + minor + "." + patch;
  }
}
