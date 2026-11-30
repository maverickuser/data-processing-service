package com.bondplatform.dataprocessing.screener.domain;

import static com.bondplatform.dataprocessing.screener.domain.ScreenerBondFixture.bond;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-05: the {@code groupKey} of LLD section 20.7. */
class IssuerGroupKeyTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ADITYA BIRLA HOUSING FINANCE LIMITED",
        "A=B/C+D?E&F",
        "Société Générale — ₹ 1,00,000",
        "भारतीय स्टेट बैंक",
        "😀 Emoji Finance",
        "x",
        "xy",
        "",
        "line\nbreak"
      })
  void roundTripsAnyIssuerNameAsUrlSafeText(String name) {
    String text = new IssuerGroupKey(name).encode();

    assertThat(text).startsWith("i.").matches("i\\.[A-Za-z0-9_-]*");
    assertThat(IssuerGroupKey.decode(text)).contains(new IssuerGroupKey(name));
  }

  @Test
  void encodesTheUnnamedGroupAsN() {
    assertThat(new IssuerGroupKey(null).encode()).isEqualTo("n");
    assertThat(IssuerGroupKey.decode("n")).contains(new IssuerGroupKey(null));
  }

  @Test
  void encodesTheUtf8BytesInUrlSafeBase64WithoutPadding() {
    // "?>" is 0x3F 0x3E: standard Base64 "Pz4=", URL-safe unpadded "Pz4"; "ÿ" is 0xC3 0xBF: "w78"
    assertThat(new IssuerGroupKey("?>").encode()).isEqualTo("i.Pz4");
    assertThat(new IssuerGroupKey("ÿ").encode()).isEqualTo("i.w78");
    assertThat(new IssuerGroupKey("~~~").encode()).isEqualTo("i.fn5-");
    assertThat(new IssuerGroupKey("???").encode()).isEqualTo("i.Pz8_");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "", "N", "n ", " n", "i", "I.QUJD", "i:QUJD", "QUJD", "i.QUJD=", "i.Pz4=", "i.Pz+", "i.Pz/",
        "i.QUJD!", "i.Q", "i.QR", "i./w", "i._w", "i.7aCA"
      })
  void refusesMalformedKeys(String text) {
    assertThat(IssuerGroupKey.decode(text)).isEmpty();
  }

  @Test
  void refusesKeysLongerThanTheCap() {
    String name = "A".repeat(766);
    String text = new IssuerGroupKey(name).encode();
    assertThat(text).hasSize(IssuerGroupKey.MAX_LENGTH);
    assertThat(IssuerGroupKey.decode(text)).contains(new IssuerGroupKey(name));

    String longer = new IssuerGroupKey(name + "AAA").encode();
    assertThat(longer).hasSizeGreaterThan(IssuerGroupKey.MAX_LENGTH);
    assertThat(IssuerGroupKey.decode(longer)).isEmpty();
  }

  @Test
  void matchesTheRowsOfItsIssuerOnly() {
    ScreenerBond named = bond("INE000000001").issuer("ALPHA").build();
    ScreenerBond other = bond("INE000000002").issuer("alpha").build();
    ScreenerBond unnamed = bond("INE000000003").issuer(null).build();

    assertThat(new IssuerGroupKey("ALPHA").matches(named)).isTrue();
    assertThat(new IssuerGroupKey("ALPHA").matches(other)).isFalse();
    assertThat(new IssuerGroupKey("ALPHA").matches(unnamed)).isFalse();
    assertThat(new IssuerGroupKey(null).matches(unnamed)).isTrue();
    assertThat(new IssuerGroupKey(null).matches(named)).isFalse();
  }
}
