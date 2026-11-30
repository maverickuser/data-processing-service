package com.bondplatform.dataprocessing.screener.domain;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The {@code groupKey} of an issuer group and the {@code group} parameter that expands it (LLD
 * section 20.7): {@code n} for the group of rows without an issuer name, otherwise {@code i.}
 * followed by the unpadded URL-safe Base64 of the issuer name's UTF-8 bytes. Each group has exactly
 * one key.
 *
 * @param issuerName the group's issuer name, or {@code null} for the unnamed group
 */
public record IssuerGroupKey(@Nullable String issuerName) {

  /** The longest {@code group} value accepted, in characters. */
  public static final int MAX_LENGTH = 1024;

  private static final String UNNAMED = "n";
  private static final String NAMED_PREFIX = "i.";
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

  /**
   * Reads a {@code group} value.
   *
   * @param text the value as sent
   * @return the key; empty when the value is longer than {@link #MAX_LENGTH}, is neither {@code n}
   *     nor {@code i.} and Base64, is padded or otherwise not the one encoding of its bytes, or the
   *     bytes are not UTF-8. The edge answers an empty result with {@code 400}
   */
  public static Optional<IssuerGroupKey> decode(String text) {
    if (text.length() > MAX_LENGTH) {
      return Optional.empty();
    }
    if (text.equals(UNNAMED)) {
      return Optional.of(new IssuerGroupKey(null));
    }
    if (!text.startsWith(NAMED_PREFIX)) {
      return Optional.empty();
    }
    String encoded = text.substring(NAMED_PREFIX.length());
    try {
      byte[] bytes = DECODER.decode(encoded);
      if (!ENCODER.encodeToString(bytes).equals(encoded)) {
        return Optional.empty();
      }
      String name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
      return Optional.of(new IssuerGroupKey(name));
    } catch (IllegalArgumentException | CharacterCodingException e) {
      return Optional.empty();
    }
  }

  /** Returns the key's text, the {@code groupKey} of a group row. */
  public String encode() {
    return issuerName == null
        ? UNNAMED
        : NAMED_PREFIX + ENCODER.encodeToString(issuerName.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * Tells whether a row belongs to this group.
   *
   * @param row a screener row
   * @return whether the row's issuer name equals this key's, both absent included
   */
  public boolean matches(ScreenerBond row) {
    return Objects.equals(issuerName, row.issuerName());
  }
}
