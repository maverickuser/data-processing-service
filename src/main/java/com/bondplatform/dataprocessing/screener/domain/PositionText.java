package com.bondplatform.dataprocessing.screener.domain;

import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/**
 * The text form of a {@link ScreenerPosition}: a sequence of fields, each {@code -} for an unknown
 * value or the value's length in characters, {@code :} and the value. Lengths make any character, a
 * line break included, safe inside a value. A reader instance reads one text once.
 */
final class PositionText {

  private final String text;
  private int index;

  private PositionText(String text) {
    this.text = text;
  }

  /**
   * Writes fields as position text.
   *
   * @param fields the values in order; {@code null} for an unknown value
   * @return the text that {@link #reader(String)} reads back into the same values
   */
  static String write(@Nullable Object... fields) {
    StringBuilder out = new StringBuilder();
    for (Object field : fields) {
      if (field == null) {
        out.append('-');
      } else {
        String value =
            switch (field) {
              case Notch notch -> notch.label();
              case BigDecimal decimal -> decimal.toPlainString();
              default -> field.toString();
            };
        out.append(value.length()).append(':').append(value);
      }
    }
    return out.toString();
  }

  /** Returns a reader positioned at the start of a text. */
  static PositionText reader(String text) {
    return new PositionText(text);
  }

  /** Reads the next field as text, {@code null} when unknown. */
  @Nullable String text() {
    if (index < text.length() && text.charAt(index) == '-') {
      index++;
      return null;
    }
    int colon = text.indexOf(':', index);
    if (colon <= index || colon - index > 4) {
      throw new IllegalArgumentException("Position field has no length");
    }
    int length = 0;
    for (int digit = index; digit < colon; digit++) {
      if (text.charAt(digit) < '0' || text.charAt(digit) > '9') {
        throw new IllegalArgumentException("Position field length is not a number");
      }
      length = length * 10 + text.charAt(digit) - '0';
    }
    if (length > text.length() - colon - 1) {
      throw new IllegalArgumentException("Position field is cut short");
    }
    index = colon + 1 + length;
    return text.substring(colon + 1, index);
  }

  /** Reads the next field as a notch label, {@code null} when unknown. */
  @Nullable Notch notch() {
    String label = text();
    return label == null
        ? null
        : Notch.forLabel(label)
            .orElseThrow(() -> new IllegalArgumentException("Position field is not a notch"));
  }

  /** Reads the next field as a decimal, {@code null} when unknown. */
  @Nullable BigDecimal decimal() {
    String value = text();
    return value == null ? null : new BigDecimal(value);
  }

  /** Reads the next field as an ISO date, {@code null} when unknown. */
  @Nullable LocalDate date() {
    String value = text();
    try {
      return value == null ? null : LocalDate.parse(value);
    } catch (DateTimeException e) {
      throw new IllegalArgumentException("Position field is not a date", e);
    }
  }

  /** Reads the next field as a known whole number. */
  BigInteger integer() {
    return new BigInteger(known(text()));
  }

  /** Reads the next field as a known, normalized ISIN. */
  Isin isin() {
    return new Isin(known(text()));
  }

  /** Checks that every field has been read. */
  void end() {
    if (index != text.length()) {
      throw new IllegalArgumentException("Position has extra fields");
    }
  }

  private static String known(@Nullable String value) {
    if (value == null) {
      throw new IllegalArgumentException("Position field must be known");
    }
    return value;
  }
}
