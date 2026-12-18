package com.bondplatform.dataprocessing.screener.domain;

import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Reads whether a bond's ratings rest on credit enhancement (LLD section 20.6, decision 0013).
 * Indian agencies mark such a rating with a {@code (CE)} suffix, or {@code (SO)} for a structured
 * obligation, as in {@code CRISIL AA (CE)}. Stateless.
 */
public final class CreditEnhancement {

  /** {@code (CE)} or {@code (SO)}, any letter case, with any whitespace inside the brackets. */
  private static final Pattern MARK =
      Pattern.compile(
          "\\(\\p{IsWhite_Space}*(?:CE|SO)\\p{IsWhite_Space}*\\)",
          Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

  private CreditEnhancement() {}

  /**
   * Returns whether a rating's text carries the credit-enhancement mark.
   *
   * @param text the rating as stored, or {@code null}
   * @return {@code true} when the text contains {@code (CE)} or {@code (SO)}
   */
  public static boolean isMarked(@Nullable String text) {
    return text != null && MARK.matcher(text).find();
  }

  /**
   * Returns whether any of a bond's current ratings carries the mark, whether or not it has a
   * notch.
   *
   * @param ratings the bond's current ratings
   * @return {@code true} when at least one rating's text is marked
   */
  public static boolean anyMarked(List<ScreenerRating> ratings) {
    return ratings.stream().anyMatch(rating -> isMarked(rating.text()));
  }
}
