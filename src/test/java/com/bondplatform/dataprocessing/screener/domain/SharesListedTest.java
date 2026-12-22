package com.bondplatform.dataprocessing.screener.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Test case U-SCR-36: the listed status of an issuer's stored CIN (LLD section 20.6). */
class SharesListedTest {

  @ParameterizedTest
  @CsvSource({
    "L65910MH1994PLC080618,LISTED",
    "l65910MH1994PLC080618,LISTED",
    "' L12345 ',LISTED",
    "U65990MH2010PTC202020,NOT_LISTED",
    "u65990,NOT_LISTED",
    "F12345,NOT_KNOWN",
    "12345,NOT_KNOWN",
    "X,NOT_KNOWN"
  })
  void readsOnlyTheFirstCharacterOfTheTrimmedCin(String cin, SharesListed expected) {
    assertThat(SharesListed.ofCin(cin)).isEqualTo(expected);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "   ", "\u00A0"})
  void noOrBlankCinIsNotKnown(@Nullable String cin) {
    assertThat(SharesListed.ofCin(cin)).isEqualTo(SharesListed.NOT_KNOWN);
  }

  @Test
  void constantsFollowTheWireAllowList() {
    assertThat(SharesListed.values())
        .containsExactly(SharesListed.LISTED, SharesListed.NOT_LISTED, SharesListed.NOT_KNOWN);
  }
}
