package com.bondplatform.dataprocessing.screener.domain;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * One guarantor on the bond details (LLD section 20.12, "Guarantors", decision 0024). The name, the
 * nature text and the details are held only for a company or a government; for any other kind they
 * may name a person, so they are never held, sent or logged.
 *
 * @param kind who gave the guarantee, from the stored nature
 * @param name the stored {@code guaranteed_by}; {@code null} unless {@code kind} may be named
 * @param nature the stored nature text; {@code null} unless {@code kind} may be named
 * @param percent the stored guaranteed share, exact, or {@code null}
 * @param details the stored {@code other_details}; {@code null} unless {@code kind} may be named
 */
public record Guarantor(
    GuarantorKind kind,
    @Nullable String name,
    @Nullable String nature,
    @Nullable BigDecimal percent,
    @Nullable String details) {

  /**
   * Checks that no withheld value is held.
   *
   * @throws IllegalArgumentException if a name, nature or details is given for a kind that may not
   *     be named
   */
  public Guarantor {
    if (!kind.isNamed() && (name != null || nature != null || details != null)) {
      throw new IllegalArgumentException("Only a company or a government guarantor is named");
    }
  }

  /**
   * Returns the guarantor of one stored guarantee.
   *
   * @param guaranteedBy the stored {@code guaranteed_by}
   * @param nature the stored {@code guarantee_nature}
   * @param otherDetails the stored {@code other_details}
   * @param percent the stored {@code guarantee_percent}
   * @return the kind and percent; the name, nature text and details only for {@link
   *     GuarantorKind#CORPORATE} and {@link GuarantorKind#GOVERNMENT}, otherwise all three {@code
   *     null}
   */
  public static Guarantor of(
      @Nullable String guaranteedBy,
      @Nullable String nature,
      @Nullable String otherDetails,
      @Nullable BigDecimal percent) {
    GuarantorKind kind = GuarantorKind.of(nature);
    if (!kind.isNamed()) {
      return new Guarantor(kind, null, null, percent, null);
    }
    return new Guarantor(kind, guaranteedBy, nature, percent, otherDetails);
  }

  /** Returns a text with the kind and percent only, so no log line can carry a guarantor. */
  @Override
  public String toString() {
    return "Guarantor[kind=" + kind + ", percent=" + percent + "]";
  }
}
