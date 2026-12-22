package com.bondplatform.dataprocessing.contract.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** The text normalizers a contract can name. */
final class TextNormalizers {

  /** {@code trim}: removes surrounding whitespace. */
  static final Normalizer TRIM = text -> new FieldResult.Valid<>(text.strip());

  /** {@code blankToNull}: treats empty or whitespace-only text as no value. */
  static final Normalizer BLANK_TO_NULL =
      text ->
          text.isBlank()
              ? new FieldResult.NoValue<>(FieldPresence.PLACEHOLDER)
              : new FieldResult.Valid<>(text);

  /** {@code uppercase}: uppercases without regard to the default locale. */
  static final Normalizer UPPERCASE =
      text -> new FieldResult.Valid<>(text.toUpperCase(Locale.ROOT));

  private static final Pattern SLASH_DATE = Pattern.compile("\\d{2}/\\d{2}/\\d{4}");

  /**
   * {@code slashDateToDash}: text of the shape {@code DD/MM/YYYY} becomes {@code DD-MM-YYYY}; any
   * other text is unchanged, so the date parser still decides whether it is a date.
   */
  static final Normalizer SLASH_DATE_TO_DASH =
      text ->
          new FieldResult.Valid<>(
              SLASH_DATE.matcher(text).matches() ? text.replace('/', '-') : text);

  private TextNormalizers() {}
}
