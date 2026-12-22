package com.bondplatform.dataprocessing.screener.domain;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Month;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The first date of a call or put option, read from its stored deadline text (LLD section 20.12,
 * "Option terms", decision 0024). Only dates the text states are read: a date is never computed
 * from a phrase such as "66 months from allotment".
 */
public final class OptionDates {

  /** A month's full English name or its three-letter abbreviation, as a whole word. */
  private static final String MONTH =
      "(january|february|march|april|may|june|july|august|september|october|november|december"
          + "|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec)";

  /** A day of the month with an optional ordinal suffix, not part of a longer number. */
  private static final String DAY = "(?<!\\d)(\\d{1,2})(?:st|nd|rd|th)?";

  /** A four-digit year, not part of a longer number. */
  private static final String YEAR = "(\\d{4})(?!\\d)";

  /**
   * Day first, as numbers, with one separator used twice: {@code 16.03.2027}, {@code 12/03/2027}.
   */
  private static final Pattern DAY_MONTH_YEAR_NUMBERS =
      Pattern.compile("(?<!\\d)(\\d{1,2})([./-])(\\d{1,2})\\2" + YEAR);

  /** ISO: {@code 2027-03-16}. */
  private static final Pattern ISO =
      Pattern.compile("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})(?!\\d)");

  /** Day before the month name: {@code 9th September 2027}, {@code 16 Sep, 2028}. */
  private static final Pattern DAY_NAMED_MONTH_YEAR =
      Pattern.compile(DAY + "\\s+" + MONTH + "\\b,?\\s+" + YEAR, Pattern.CASE_INSENSITIVE);

  /** Month name before the day: {@code May 18, 2027}, {@code September 25th 2031}. */
  private static final Pattern NAMED_MONTH_DAY_YEAR =
      Pattern.compile(
          "\\b" + MONTH + "\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+" + YEAR, Pattern.CASE_INSENSITIVE);

  private OptionDates() {}

  /**
   * Returns the one date an option's deadline text states.
   *
   * @param text the stored deadline text, or {@code null}
   * @return the date when the text states exactly one distinct valid calendar date, in any of the
   *     forms of LLD section 20.12, case ignored; empty for no text, no date, two or more different
   *     dates, or any impossible date such as {@code 31/02/2027}
   */
  public static Optional<LocalDate> firstStated(@Nullable String text) {
    if (text == null) {
      return Optional.empty();
    }
    Set<LocalDate> stated = new HashSet<>();
    try {
      Matcher numbers = DAY_MONTH_YEAR_NUMBERS.matcher(text);
      while (numbers.find()) {
        stated.add(date(numbers.group(4), numbers.group(3), numbers.group(1)));
      }
      Matcher iso = ISO.matcher(text);
      while (iso.find()) {
        stated.add(date(iso.group(1), iso.group(2), iso.group(3)));
      }
      Matcher dayFirst = DAY_NAMED_MONTH_YEAR.matcher(text);
      while (dayFirst.find()) {
        stated.add(namedMonthDate(dayFirst.group(3), dayFirst.group(2), dayFirst.group(1)));
      }
      Matcher monthFirst = NAMED_MONTH_DAY_YEAR.matcher(text);
      while (monthFirst.find()) {
        stated.add(namedMonthDate(monthFirst.group(3), monthFirst.group(1), monthFirst.group(2)));
      }
    } catch (DateTimeException impossibleDate) {
      // A stated date that is not a calendar date leaves the first date unknown
      return Optional.empty();
    }
    return stated.size() == 1 ? Optional.of(stated.iterator().next()) : Optional.empty();
  }

  private static LocalDate date(String year, String month, String day) {
    return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day));
  }

  private static LocalDate namedMonthDate(String year, String monthName, String day) {
    String prefix = monthName.substring(0, 3).toUpperCase(Locale.ROOT);
    for (Month month : Month.values()) {
      if (month.name().startsWith(prefix)) {
        return LocalDate.of(Integer.parseInt(year), month, Integer.parseInt(day));
      }
    }
    throw new IllegalStateException("The month pattern admits only English month names");
  }
}
