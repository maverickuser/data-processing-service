package com.bondplatform.dataprocessing.screener.domain;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * What a scheduled payment is, read from its stored event type (LLD section 20.12), declared in the
 * order payments due on one date are listed.
 */
public enum PaymentKind {
  /** {@code Interest}: interest only. */
  INTEREST,
  /** {@code Partial Redemption}: part of the face value, with the period's interest. */
  PARTIAL_REDEMPTION,
  /** Any other event naming a redemption, such as {@code Full Redemption}: the rest of it. */
  FULL_REDEMPTION,
  /** Any other event type, or none: shown with its total only. */
  OTHER;

  /**
   * Reads an event type, trimmed and uppercased.
   *
   * @param eventType the stored {@code event_type}, or {@code null}
   * @return {@code INTEREST} for {@code INTEREST}, {@code PARTIAL_REDEMPTION} for {@code PARTIAL
   *     REDEMPTION}, {@code FULL_REDEMPTION} for any other text containing {@code REDEMPTION}, and
   *     {@code OTHER} otherwise
   */
  public static PaymentKind of(@Nullable String eventType) {
    if (eventType == null) {
      return OTHER;
    }
    String normalized = eventType.strip().toUpperCase(Locale.ROOT);
    if (normalized.equals("INTEREST")) {
      return INTEREST;
    }
    if (normalized.equals("PARTIAL REDEMPTION")) {
      return PARTIAL_REDEMPTION;
    }
    return normalized.contains("REDEMPTION") ? FULL_REDEMPTION : OTHER;
  }
}
