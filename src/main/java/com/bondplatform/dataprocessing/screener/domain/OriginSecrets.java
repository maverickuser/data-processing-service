package com.bondplatform.dataprocessing.screener.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The origin secrets the screener routes accept (LLD section 20.10): one value, or two while a
 * rotation is under way, each at least {@value #MINIMUM_LENGTH} characters.
 *
 * <p>The values are never shown: neither {@link #toString()} nor any error message contains them.
 */
public final class OriginSecrets {

  /** The fewest characters an accepted value may have. */
  public static final int MINIMUM_LENGTH = 32;

  /** The most values accepted at once: the current one and the one being rotated in. */
  public static final int MAXIMUM_VALUES = 2;

  private final List<byte[]> values;

  private OriginSecrets(List<byte[]> values) {
    this.values = values;
  }

  /**
   * Reads the comma-separated values of {@code SCREENER_ORIGIN_SECRETS}. Values are taken exactly
   * as written; nothing is trimmed.
   *
   * @throws IllegalArgumentException if the text is missing or empty, has more than {@value
   *     #MAXIMUM_VALUES} values, or has a value shorter than {@value #MINIMUM_LENGTH} characters
   *     (an empty value included); the message names the rule, never a value
   */
  public static OriginSecrets parse(@Nullable String commaSeparated) {
    if (commaSeparated == null || commaSeparated.isEmpty()) {
      throw new IllegalArgumentException(
          "SCREENER_ORIGIN_SECRETS is required when the read routes are on");
    }
    String[] parts = commaSeparated.split(",", -1);
    if (parts.length > MAXIMUM_VALUES) {
      throw new IllegalArgumentException(
          "SCREENER_ORIGIN_SECRETS holds at most " + MAXIMUM_VALUES + " comma-separated values");
    }
    for (String part : parts) {
      if (part.length() < MINIMUM_LENGTH) {
        throw new IllegalArgumentException(
            "Each SCREENER_ORIGIN_SECRETS value has at least " + MINIMUM_LENGTH + " characters");
      }
    }
    return new OriginSecrets(
        Arrays.stream(parts).map(part -> part.getBytes(StandardCharsets.UTF_8)).toList());
  }

  /**
   * Tells whether the header value equals one of the accepted values exactly, case included.
   *
   * <p>Every accepted value is compared, each in time that depends only on the header's length, so
   * the time taken reveals neither which value matched nor how much of one did.
   *
   * @param header the {@code X-Screener-Origin-Secret} value, or {@code null} when it was not sent
   */
  public boolean accepts(@Nullable String header) {
    if (header == null) {
      return false;
    }
    byte[] sent = header.getBytes(StandardCharsets.UTF_8);
    boolean accepted = false;
    for (byte[] value : values) {
      // MessageDigest.isEqual takes time proportional to its first argument's length only
      accepted |= MessageDigest.isEqual(sent, value);
    }
    return accepted;
  }

  /** Returns how many values are accepted, without showing them. */
  @Override
  public String toString() {
    return "OriginSecrets[" + values.size() + " values]";
  }
}
