package com.bondplatform.dataprocessing.bondyield.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NavigableSet;
import java.util.OptionalInt;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The closed patterns that read NSDL's free-text coupon terms (LLD section 28.1). What does not
 * match is never guessed. Pure.
 */
final class TermTexts {

  /** The patterns are for short terms; a longer text is not parsed. */
  private static final int LONGEST_TEXT = 500;

  private static final Pattern MONTHLY = words("MONTHLY|TWELVE TIMES|EVERY MONTH|EACH MONTH");
  private static final Pattern QUARTERLY = words("QUARTERLY|QUARTER BASIS|FOUR TIMES");
  private static final Pattern HALF_YEARLY =
      words(
          "HALF YEARLY|HALFYEARLY|SEMI ANNUAL|SEMI ANNUALLY|SEMIANNUAL|SEMIANNUALLY|TWICE A YEAR");
  private static final Pattern YEARLY = words("ANNUAL|ANNUALLY|ONCE A YEAR");

  /** Names a day of each year too, so it counts only when no other class matches. */
  private static final Pattern EVERY_YEAR = words("EVERY YEAR|EACH YEAR");

  private static final Pattern THRICE = words("THRICE");

  /** BI- doubles or halves the period it precedes, so such a text names no class. */
  private static final Pattern BI =
      Pattern.compile("\\bBI(?: |(?=ANNUAL|MONTHLY|QUARTERLY|YEARLY))");

  private static final Pattern SPACES = Pattern.compile("[\\s-]+");

  /** A whole or decimal number; a bare {@code .5} only where no letter or digit precedes it. */
  private static final Pattern NUMBER =
      Pattern.compile("\\d+(?:\\.\\d+)?|(?<![A-Za-z0-9.])\\.\\d+");

  private static final BigDecimal RATE_LIMIT = BigDecimal.valueOf(50);

  private TermTexts() {}

  /**
   * Returns the payments a year a frequency text names: exactly one class of 12, 4, 2 or 1, no
   * "thrice" and no BI prefix, otherwise empty.
   */
  static OptionalInt frequency(String text) {
    if (text.length() > LONGEST_TEXT) {
      return OptionalInt.empty();
    }
    String words = SPACES.matcher(text.toUpperCase(Locale.ROOT)).replaceAll(" ");
    if (THRICE.matcher(words).find() || BI.matcher(words).find()) {
      return OptionalInt.empty();
    }
    List<Integer> classes = new ArrayList<>();
    if (MONTHLY.matcher(words).find()) {
      classes.add(12);
    }
    if (QUARTERLY.matcher(words).find()) {
      classes.add(4);
    }
    if (HALF_YEARLY.matcher(words).find()) {
      classes.add(2);
    }
    String rest = HALF_YEARLY.matcher(words).replaceAll(" ");
    if (YEARLY.matcher(rest).find() || (classes.isEmpty() && EVERY_YEAR.matcher(rest).find())) {
      classes.add(1);
    }
    return classes.size() == 1 ? OptionalInt.of(classes.getFirst()) : OptionalInt.empty();
  }

  /**
   * Returns the distinct numbers of a rate text that are above 0 and below 50, in percent,
   * ascending; empty for none or for a text too long to parse.
   */
  static NavigableSet<BigDecimal> rates(String text) {
    NavigableSet<BigDecimal> rates = new TreeSet<>();
    if (text.length() > LONGEST_TEXT) {
      return rates;
    }
    Matcher number = NUMBER.matcher(text);
    while (number.find()) {
      BigDecimal value = new BigDecimal(number.group());
      if (value.signum() > 0 && value.compareTo(RATE_LIMIT) < 0) {
        rates.add(value);
      }
    }
    return rates;
  }

  private static Pattern words(String alternatives) {
    return Pattern.compile("\\b(?:" + alternatives + ")\\b");
  }
}
