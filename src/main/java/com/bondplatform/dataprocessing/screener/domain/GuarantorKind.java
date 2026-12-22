package com.bondplatform.dataprocessing.screener.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Who gave a guarantee, from its stored nature (LLD section 20.12, "Guarantors", decision 0024).
 * Only {@link #CORPORATE} and {@link #GOVERNMENT} guarantors may be named: an allow-list, so a new
 * or unknown nature is never sent with a name.
 */
public enum GuarantorKind {
  /** A company: nature {@code Corporate}. */
  CORPORATE,
  /** A government: nature {@code Government}, or {@code Goverment} as NSDL spells it. */
  GOVERNMENT,
  /** A person: nature {@code Personal}. */
  PERSONAL,
  /** Any other nature, or none. */
  OTHER;

  /**
   * Returns the kind of a stored nature, trimmed and with case ignored.
   *
   * @param nature the stored {@code guarantee_nature}, or {@code null}
   * @return the kind; {@link #OTHER} for {@code null} or any unlisted text
   */
  public static GuarantorKind of(@Nullable String nature) {
    if (nature == null) {
      return OTHER;
    }
    return switch (nature.strip().toLowerCase(Locale.ROOT)) {
      case "corporate" -> CORPORATE;
      case "government", "goverment" -> GOVERNMENT;
      case "personal" -> PERSONAL;
      default -> OTHER;
    };
  }

  /** Returns whether a guarantor of this kind may be named: a company or a government. */
  public boolean isNamed() {
    return this == CORPORATE || this == GOVERNMENT;
  }
}
