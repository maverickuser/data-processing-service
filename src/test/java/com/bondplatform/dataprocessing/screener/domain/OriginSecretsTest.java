package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-11: reading and checking the accepted screener origin secrets. */
class OriginSecretsTest {

  private static final String CURRENT = "a".repeat(31) + "1";
  private static final String NEXT = "B".repeat(47) + "2";

  @Test
  void oneValueAcceptsOnlyItselfExactly() {
    OriginSecrets secrets = OriginSecrets.parse(CURRENT);

    assertThat(secrets.accepts(CURRENT)).isTrue();
    assertThat(secrets.accepts(CURRENT.toUpperCase(Locale.ROOT))).isFalse();
    assertThat(secrets.accepts(CURRENT + "x")).isFalse();
    assertThat(secrets.accepts(CURRENT.substring(1))).isFalse();
    assertThat(secrets.accepts(" " + CURRENT)).isFalse();
    assertThat(secrets.accepts("")).isFalse();
    assertThat(secrets.accepts(null)).isFalse();
  }

  @Test
  void eachOfTwoValuesIsAcceptedDuringRotation() {
    OriginSecrets secrets = OriginSecrets.parse(CURRENT + "," + NEXT);

    assertThat(secrets.accepts(CURRENT)).isTrue();
    assertThat(secrets.accepts(NEXT)).isTrue();
    assertThat(secrets.accepts(CURRENT + "," + NEXT)).isFalse();
    assertThat(secrets.accepts(NEXT.toLowerCase(Locale.ROOT))).isFalse();
  }

  @ParameterizedTest
  @NullAndEmptySource
  void missingSettingIsRefused(@Nullable String setting) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> OriginSecrets.parse(setting))
        .withMessageContaining("SCREENER_ORIGIN_SECRETS is required");
  }

  @Test
  void moreThanTwoValuesAreRefusedWithoutShowingThem() {
    String three = CURRENT + "," + NEXT + "," + CURRENT;

    assertThatIllegalArgumentException()
        .isThrownBy(() -> OriginSecrets.parse(three))
        .withMessageContaining("at most 2")
        .withMessageNotContaining(CURRENT)
        .withMessageNotContaining(NEXT);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "short",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1,",
        ",aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1,short"
      })
  void valueUnder32CharactersIsRefusedWithoutShowingIt(String setting) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> OriginSecrets.parse(setting))
        .withMessageContaining("at least 32 characters")
        .withMessageNotContaining("short")
        .withMessageNotContaining("aaaa");
  }

  @Test
  void exactly32CharactersAreEnough() {
    assertThat(OriginSecrets.parse(CURRENT).accepts(CURRENT)).isTrue();
    assertThat(CURRENT).hasSize(OriginSecrets.MINIMUM_LENGTH);
  }

  @Test
  void textFormNeverShowsTheValues() {
    assertThat(OriginSecrets.parse(CURRENT + "," + NEXT))
        .hasToString("OriginSecrets[2 values]")
        .asString()
        .doesNotContain(CURRENT, NEXT);
  }
}
