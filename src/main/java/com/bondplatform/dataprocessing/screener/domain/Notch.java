package com.bondplatform.dataprocessing.screener.domain;

import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * A long-term rating notch read from a rating's text (LLD section 20.6), declared from best to
 * worst. Each notch has its label as written in ratings and responses, its grade, and its rank.
 */
public enum Notch {
  /** {@code AAA}, rank 1. */
  AAA("AAA", RatingGrade.AAA, 1),
  /** {@code AA+}, rank 2. */
  AA_PLUS("AA+", RatingGrade.AA, 2),
  /** {@code AA}, rank 3. */
  AA("AA", RatingGrade.AA, 3),
  /** {@code AA-}, rank 4. */
  AA_MINUS("AA-", RatingGrade.AA, 4),
  /** {@code A+}, rank 5. */
  A_PLUS("A+", RatingGrade.A, 5),
  /** {@code A}, rank 6. */
  A("A", RatingGrade.A, 6),
  /** {@code A-}, rank 7. */
  A_MINUS("A-", RatingGrade.A, 7),
  /** {@code BBB+}, rank 8. */
  BBB_PLUS("BBB+", RatingGrade.BBB, 8),
  /** {@code BBB}, rank 9. */
  BBB("BBB", RatingGrade.BBB, 9),
  /** {@code BBB-}, rank 10. */
  BBB_MINUS("BBB-", RatingGrade.BBB, 10),
  /** {@code BB+}, rank 11. */
  BB_PLUS("BB+", RatingGrade.BELOW_BBB, 11),
  /** {@code BB}, rank 12. */
  BB("BB", RatingGrade.BELOW_BBB, 12),
  /** {@code BB-}, rank 13. */
  BB_MINUS("BB-", RatingGrade.BELOW_BBB, 13),
  /** {@code B+}, rank 14. */
  B_PLUS("B+", RatingGrade.BELOW_BBB, 14),
  /** {@code B}, rank 15. */
  B("B", RatingGrade.BELOW_BBB, 15),
  /** {@code B-}, rank 16. */
  B_MINUS("B-", RatingGrade.BELOW_BBB, 16),
  /** {@code C}, rank 17. */
  C("C", RatingGrade.BELOW_BBB, 17),
  /** {@code D}, rank 18. */
  D("D", RatingGrade.DEFAULT, 18);

  /**
   * Hyphens and minus signs read as {@code -}: U+2010 to U+2013, U+2212, U+FE63 and U+FF0D. The em
   * dash U+2014 and the horizontal bar U+2015 are not among them, so they bound a token.
   */
  private static final Pattern MINUS_VARIANT =
      Pattern.compile("[\\u2010-\\u2013\\u2212\\uFE63\\uFF0D]");

  /**
   * A split {@code N/A} or {@code N.A.} standing as a whole token, which reads as {@code NA}. A
   * following {@code +} or {@code -} does not stop the match, so {@code N/A+} reads as {@code NA+},
   * a token that is no notch.
   */
  private static final Pattern SPLIT_NOT_APPLICABLE =
      Pattern.compile(
          "(?<![\\p{L}\\p{M}\\p{Nd}+-])N\\p{IsWhite_Space}*[./]\\p{IsWhite_Space}*A\\.?"
              + "(?![\\p{L}\\p{M}\\p{Nd}])");

  /** Plus signs read as {@code +}: U+FE62 and U+FF0B. */
  private static final Pattern PLUS_VARIANT = Pattern.compile("[\\uFE62\\uFF0B]");

  /** Whitespace and punctuation, ignored when checking for a not-rated text. */
  private static final Pattern WHITESPACE_OR_PUNCTUATION =
      Pattern.compile("[\\p{IsWhite_Space}\\p{P}]+");

  /** What remains of a text that says it is not rated, once whitespace and punctuation are gone. */
  private static final Set<String> NOT_RATED = Set.of("NA", "NR", "NOTRATED");

  /**
   * A run of characters that bound a token: anything but a letter, combining mark, digit, {@code +}
   * or {@code -}.
   */
  private static final Pattern TOKEN_BOUNDARY = Pattern.compile("[^\\p{L}\\p{M}\\p{Nd}+-]+");

  private static final Map<String, Notch> BY_LABEL =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(Notch::label, Function.identity()));

  private final String label;
  private final RatingGrade grade;
  private final int rank;

  Notch(String label, RatingGrade grade, int rank) {
    this.label = label;
    this.grade = grade;
    this.rank = rank;
  }

  /**
   * Reads the notch of a rating's text.
   *
   * <p>The text is NFC-normalised and uppercased. Text containing {@code WITHDRAWN} or {@code
   * SUSPENDED} has no notch. Otherwise every {@code (…)} and {@code […]} segment is replaced by a
   * space, dash and plus variants are read as {@code -} and {@code +}, and a split {@code N/A} or
   * {@code N.A.} token reads as {@code NA}. What remains has no notch when, ignoring whitespace and
   * punctuation, it is {@code NA}, {@code NR} or {@code NOT RATED}. Otherwise the notch is the
   * first whole token equal to a notch label, a token being bounded by the start, the end, or a
   * character other than a letter, combining mark, digit, {@code +} or {@code -}. Short-term scales
   * such as {@code A1+} have none.
   *
   * @param text the rating as stored, possibly {@code null} or blank
   * @return the notch, or empty when the text has none
   */
  public static Optional<Notch> read(@Nullable String text) {
    if (text == null) {
      return Optional.empty();
    }
    String uppercased = Normalizer.normalize(text, Normalizer.Form.NFC).toUpperCase(Locale.ROOT);
    if (uppercased.contains("WITHDRAWN") || uppercased.contains("SUSPENDED")) {
      return Optional.empty();
    }
    String remaining =
        SPLIT_NOT_APPLICABLE
            .matcher(withPlainSigns(withoutBracketedSegments(uppercased)))
            .replaceAll("NA");
    if (NOT_RATED.contains(WHITESPACE_OR_PUNCTUATION.matcher(remaining).replaceAll(""))) {
      return Optional.empty();
    }
    return TOKEN_BOUNDARY
        .splitAsStream(remaining)
        .map(BY_LABEL::get)
        .filter(notch -> notch != null)
        .findFirst();
  }

  /**
   * Replaces each closed {@code (…)} or {@code […]} segment, nested ones included, by one space in
   * a single pass. An unclosed bracket stays. A closing bracket that does not match the innermost
   * open bracket, or has none, stays and clears all open brackets, so no segment spans it.
   */
  private static String withoutBracketedSegments(String text) {
    StringBuilder kept = new StringBuilder(text.length());
    Deque<Integer> openSegmentStarts = new ArrayDeque<>();
    for (int index = 0; index < text.length(); index++) {
      char character = text.charAt(index);
      if (character == '(' || character == '[') {
        openSegmentStarts.push(kept.length());
        kept.append(character);
      } else if (character == ')' || character == ']') {
        closeSegment(kept, openSegmentStarts, character);
      } else {
        kept.append(character);
      }
    }
    return kept.toString();
  }

  private static void closeSegment(
      StringBuilder kept, Deque<Integer> openSegmentStarts, char closing) {
    Integer start = openSegmentStarts.peek();
    char opening = closing == ')' ? '(' : '[';
    if (start == null || kept.charAt(start) != opening) {
      openSegmentStarts.clear();
      kept.append(closing);
      return;
    }
    openSegmentStarts.pop();
    kept.setLength(start);
    kept.append(' ');
  }

  private static String withPlainSigns(String text) {
    return PLUS_VARIANT.matcher(MINUS_VARIANT.matcher(text).replaceAll("-")).replaceAll("+");
  }

  /**
   * Returns the notch whose label is exactly a text.
   *
   * @param label a label such as {@code AA+}
   * @return the notch, or empty when no notch has that label
   */
  static Optional<Notch> forLabel(String label) {
    return Optional.ofNullable(BY_LABEL.get(label));
  }

  /** Returns the notch as written in ratings and responses, such as {@code AA+}. */
  public String label() {
    return label;
  }

  /** Returns the grade this notch belongs to; never {@link RatingGrade#UNRATED}. */
  public RatingGrade grade() {
    return grade;
  }

  /** Returns the rank, from 1 for {@code AAA} to 18 for {@code D}; a lower rank is better. */
  public int rank() {
    return rank;
  }
}
