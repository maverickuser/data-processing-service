package com.bondplatform.dataprocessing.screener.domain;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The terms of a call or put option on the bond details (LLD section 20.12, "Option terms",
 * decision 0024): the four stored texts as stored, and the first date the deadline text states with
 * whether it is before the as-of date, so the site compares no date.
 *
 * @param firstDate the one date the deadline text states, or {@code null}
 * @param firstDatePassed whether {@code firstDate} is before the as-of date; {@code null} exactly
 *     when {@code firstDate} is
 * @param dates the stored dates text
 * @param deadline the stored deadline text
 * @param notice the stored notice text
 * @param priceBasis the stored price basis text
 */
public record OptionTerms(
    @Nullable LocalDate firstDate,
    @Nullable Boolean firstDatePassed,
    @Nullable String dates,
    @Nullable String deadline,
    @Nullable String notice,
    @Nullable String priceBasis) {

  /** The texts, trimmed and in lower case, that say nothing about an option. */
  private static final Set<String> NOT_MEANINGFUL =
      Set.of("-", "n.a.", "n.a", "na", "nil", "not applicable");

  /** NSDL's dates text holds the dates in its first pieces and a remark after them. */
  private static final int DATE_PIECES = 3;

  /**
   * Checks that the passed flag is known exactly when the first date is.
   *
   * @throws IllegalArgumentException if one of {@code firstDate} and {@code firstDatePassed} is
   *     {@code null} and the other is not
   */
  public OptionTerms {
    if ((firstDate == null) != (firstDatePassed == null)) {
      throw new IllegalArgumentException("Whether a first date passed is known only with a date");
    }
  }

  /**
   * Reads an option's four stored texts.
   *
   * @param dates the stored dates text, pieces separated by {@code ;}
   * @param deadline the stored deadline text, the only text a first date is read from
   * @param notice the stored notice text
   * @param priceBasis the stored price basis text, which alone never puts an option on record
   * @param asOfDate the as-of date of the screener copy
   * @return the terms when the option is on record (a meaningful deadline or notice text, or a
   *     meaningful piece among the first three of the dates text); otherwise {@code null}
   */
  public static @Nullable OptionTerms of(
      @Nullable String dates,
      @Nullable String deadline,
      @Nullable String notice,
      @Nullable String priceBasis,
      LocalDate asOfDate) {
    if (!isMeaningful(deadline) && !isMeaningful(notice) && !hasMeaningfulDatePiece(dates)) {
      return null;
    }
    LocalDate firstDate = OptionDates.firstStated(deadline).orElse(null);
    Boolean passed = firstDate == null ? null : firstDate.isBefore(asOfDate);
    return new OptionTerms(firstDate, passed, dates, deadline, notice, priceBasis);
  }

  private static boolean hasMeaningfulDatePiece(@Nullable String dates) {
    if (dates == null) {
      return false;
    }
    String[] pieces = dates.split(";", DATE_PIECES + 1);
    for (int i = 0; i < Math.min(DATE_PIECES, pieces.length); i++) {
      if (isMeaningful(pieces[i])) {
        return true;
      }
    }
    return false;
  }

  private static boolean isMeaningful(@Nullable String text) {
    if (text == null) {
      return false;
    }
    String trimmed = text.strip().toLowerCase(Locale.ROOT);
    return !trimmed.isEmpty() && !NOT_MEANINGFUL.contains(trimmed);
  }
}
