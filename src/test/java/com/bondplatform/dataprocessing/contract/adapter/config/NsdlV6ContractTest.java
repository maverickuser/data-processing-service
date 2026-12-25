package com.bondplatform.dataprocessing.contract.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.canonical.domain.JsonCanonicalField;
import com.bondplatform.dataprocessing.canonical.domain.JsonFileCanonical;
import com.bondplatform.dataprocessing.canonical.domain.NsdlContract;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.domain.ContractHash;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import com.bondplatform.dataprocessing.contract.domain.SourceContract.JsonField;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Test case U-CON-12 (decision 0038, LLD 28.1): NSDL contract v6 is v5 plus the ten term scalars,
 * it extracts them, and a no-value input gives no update.
 */
class NsdlV6ContractTest {

  /** The scalar paths of LLD 28.1, with their canonical names. */
  private static final Map<String, String> TERMS =
      Map.ofEntries(
          Map.entry("coupon_basis", "$.coupensVo.couponDetails.couponBasis"),
          Map.entry("coupon_rate_text", "$.coupensVo.couponDetails.couponRate"),
          Map.entry("coupon_reset_text", "$.coupensVo.couponDetails.couponResetProcess"),
          Map.entry(
              "interest_frequency_text", "$.coupensVo.couponDetails.interestPaymentFrequency"),
          Map.entry("day_count_convention", "$.coupensVo.couponDetails.dayCountConvention"),
          Map.entry("step_up_available", "$.coupensVo.stepStatus.stepUpAvail"),
          Map.entry("step_down_available", "$.coupensVo.stepStatus.stepDownAvail"),
          Map.entry("redemption_premium", "$.redemptionPremiumDetails"),
          Map.entry("perpetual_in_nature", "$.instrumentsVo.instruments.perpetualInNature"),
          Map.entry("instrument_description", "$.instrumentsVo.instruments.instrumentDesc"));

  private static final String EVERY_TERM =
      """
      {"coupensVo": {"couponDetails": {"couponBasis": "%1$s", "couponRate": "%1$s",
         "couponResetProcess": "%1$s", "interestPaymentFrequency": "%1$s",
         "dayCountConvention": "%1$s"},
         "stepStatus": {"stepUpAvail": "%1$s", "stepDownAvail": "%1$s"}},
       "redemptionPremiumDetails": "%1$s",
       "instrumentsVo": {"instruments": {"perpetualInNature": "%1$s", "instrumentDesc": "%1$s"}}}
      """;

  @Test
  void theNsdlUrnResolvesToVersionSix() {
    var pinned = NsdlContract.PINNED;

    assertThat(pinned.source().id().name()).isEqualTo("nsdl-security-json-v6");
    assertThat(pinned.mapping().id().name()).isEqualTo("nsdl-security-mapping-v6");
    assertThat(pinned.source().dataset())
        .isEqualTo(new DatasetUrn("urn:bond-platform:dataset:nsdl-security"));
  }

  @Test
  void versionSixIsVersionFivePlusTheTenTerms() {
    SourceContract.Json v5 = load("nsdl-security-json-v5");
    SourceContract.Json v6 = load("nsdl-security-json-v6");

    assertThat(paths(v6)).containsAllEntriesOf(paths(v5)).containsAllEntriesOf(TERMS);
    assertThat(paths(v6)).hasSize(paths(v5).size() + TERMS.size());
    assertThat(v6.collections()).isEqualTo(v5.collections());
  }

  @Test
  void theTermsAreExtractedAsText() {
    Map<String, String> values = terms(EVERY_TERM.formatted("Yes"));

    assertThat(values).containsOnlyKeys(TERMS.keySet()).containsValue("Yes");
  }

  @ParameterizedTest
  @ValueSource(strings = {"-", "N.A.", " "})
  void noValueInputGivesNoUpdate(String noValue) {
    assertThat(terms(EVERY_TERM.formatted(noValue))).isEmpty();
  }

  @Test
  void versionFiveKeepsItsContentHash() {
    assertThat(hash("nsdl-security-json-v5"))
        .isEqualTo("sha256:e895710b70da7bc9bcc4b0703d53873853cb019d333969e276c0d1915b67ae02");
    assertThat(hash("nsdl-security-mapping-v5"))
        .isEqualTo("sha256:21199b50e4cddb6513f239a9acf27924bae64bf46816391969e6ede0bb9e7a87");
  }

  private static Map<String, String> terms(String json) {
    JsonFileCanonical.Read read = NsdlContract.canonical(json);
    assertThat(read.scalars())
        .filteredOn(field -> TERMS.containsKey(field.name()))
        .allSatisfy(field -> assertThat(field.errors()).isEmpty());
    return read.scalars().stream()
        .filter(field -> TERMS.containsKey(field.name()) && field.isUsable())
        .collect(
            Collectors.toMap(
                JsonCanonicalField::name, field -> Objects.requireNonNull(field.parsedValue())));
  }

  private static Map<String, String> paths(SourceContract.Json contract) {
    return contract.scalars().stream().collect(Collectors.toMap(JsonField::name, JsonField::path));
  }

  private static SourceContract.Json load(String name) {
    return (SourceContract.Json)
        new YamlContractLoader()
            .loadSourceContract(new String(bytes(name), StandardCharsets.UTF_8));
  }

  private static String hash(String name) {
    return ContractHash.of(bytes(name));
  }

  private static byte[] bytes(String name) {
    try (InputStream stream =
        Objects.requireNonNull(
            NsdlV6ContractTest.class.getResourceAsStream("/contracts/" + name + ".yaml"))) {
      return stream.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
