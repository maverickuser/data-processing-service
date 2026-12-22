package com.bondplatform.dataprocessing.contract.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.adapter.config.ContractProperties.ContractPair;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.application.PinnedContracts;
import com.bondplatform.dataprocessing.contract.domain.ContractHash;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.InternalModel;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import com.bondplatform.dataprocessing.contract.domain.SourceContract.JsonCollection;
import com.bondplatform.dataprocessing.contract.domain.SourceContract.JsonField;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Test cases U-CON-01 and U-CON-06 for the NSDL contracts of decision 0022: the URN resolves to v5,
 * v5 selects exactly the paths of LLD 13.2 and maps the guarantees, and the shipped v4 files are
 * unchanged.
 */
class NsdlV5ContractTest {

  private static final DatasetUrn NSDL = new DatasetUrn("urn:bond-platform:dataset:nsdl-security");

  /** The scalar paths of LLD 13.2 and 15.3 that decision 0022 adds, with their canonical names. */
  private static final Map<String, String> ADDED_SCALARS =
      Map.ofEntries(
          Map.entry("security_name", "$.secType"),
          Map.entry("former_issuer_name_1", "$.formerNameOne"),
          Map.entry("former_issuer_name_2", "$.formerNameTwo"),
          Map.entry("former_issuer_name_3", "$.formerNameThree"),
          Map.entry("issuer_cin", "$.cin"),
          Map.entry("issuer_nature", "$.issuerTypeNature"),
          Map.entry("industry_macro", "$.macro"),
          Map.entry("industry_sector", "$.sector"),
          Map.entry("industry", "$.industry"),
          Map.entry("industry_basic", "$.basicIndusrty"),
          Map.entry("issue_mode", "$.instrumentsVo.instruments.modeOfIssue"),
          Map.entry("tax_free", "$.instrumentsVo.instruments.taxFree"),
          Map.entry("income_tax_section", "$.instrumentsVo.instruments.incomeTaxSection"),
          Map.entry(
              "subscription_opening_date", "$.instrumentsVo.instruments.scheduledOpeningDate"),
          Map.entry(
              "subscription_scheduled_closing_date",
              "$.instrumentsVo.instruments.scheduledClosingDate"),
          Map.entry(
              "subscription_actual_closing_date", "$.instrumentsVo.instruments.actualClosingDate"),
          Map.entry("guarantee_status", "$.instrumentsVo.creditEnhancement.guarantee"),
          Map.entry("redemption_type", "$.redemptionType"),
          Map.entry("defaulted_redemption", "$.defaultedRedemption"),
          Map.entry("call_option_dates", "$.callOption.specifiedDates"),
          Map.entry("call_option_deadline", "$.callOption.deadlineDate"),
          Map.entry("call_option_notice", "$.callOption.notificationTime"),
          Map.entry("call_option_price_basis", "$.callOption.discount"),
          Map.entry("put_option_dates", "$.putOption.specifiedDates"),
          Map.entry("put_option_deadline", "$.putOption.deadlineDate"),
          Map.entry("put_option_notice", "$.putOption.notificationTime"),
          Map.entry("put_option_price_basis", "$.putOption.discount"));

  private final ContractRegistry registry =
      new ClasspathContractCatalog(
              new YamlContractLoader(), new ContractValidator(RuleRegistry.standard()))
          .load(List.of(new ContractPair("nsdl-security-json-v5", "nsdl-security-mapping-v5")));

  // U-CON-01, U-CON-06
  @Test
  void nsdlUrnResolvesToVersionFive() {
    PinnedContracts pinned = registry.contractsFor(NSDL);

    assertThat(pinned.source().id().name()).isEqualTo("nsdl-security-json-v5");
    assertThat(pinned.mapping().id().name()).isEqualTo("nsdl-security-mapping-v5");
  }

  // U-CON-06: v5 selects the v4 paths and exactly the added ones, and nothing else
  @Test
  void versionFiveSelectsTheVersionFourPathsAndExactlyTheAddedOnes() {
    Map<String, String> v4 = scalarPaths(load("nsdl-security-json-v4"));
    Map<String, String> v5 = scalarPaths(load("nsdl-security-json-v5"));

    assertThat(v5).containsAllEntriesOf(v4).containsAllEntriesOf(ADDED_SCALARS);
    assertThat(v5).hasSize(v4.size() + ADDED_SCALARS.size());
    assertThat(v5.keySet()).doesNotContain("instrument_description", "lei");
    Map<String, String> unchangedCollections = collectionPaths(load("nsdl-security-json-v4"));
    assertThat(collectionPaths(load("nsdl-security-json-v5")))
        .containsAllEntriesOf(unchangedCollections)
        .containsEntry("guarantees", "$.instrumentsVo.creditEnhancement.guaranteeDetails[*]")
        .hasSize(unchangedCollections.size() + 1);
  }

  // U-CON-06 and U-JSON-22: only the three guarantee text fields withhold their raw value
  @Test
  void onlyTheGuarantorTextFieldsWithholdTheirRawValue() {
    SourceContract.Json v5 = load("nsdl-security-json-v5");

    assertThat(v5.scalars()).noneMatch(JsonField::withholdRawValue);
    assertThat(v5.collections())
        .flatExtracting(JsonCollection::fields)
        .filteredOn(JsonField::withholdRawValue)
        .extracting(JsonField::name)
        .containsExactly("guaranteed_by", "guarantee_nature", "other_details");
  }

  // U-CON-06: v5 maps every added scalar to a security field and guarantees to its own table
  @Test
  void versionFiveMapsTheAddedScalarsAndTheGuarantees() {
    var mapping = registry.contractsFor(NSDL).mapping();

    assertThat(mapping.primary().fields().keySet()).containsAll(ADDED_SCALARS.keySet());
    assertThat(mapping.primary().fields().values())
        .allMatch(
            field ->
                InternalModel.target(InternalModel.SECURITIES)
                    .orElseThrow()
                    .fields()
                    .containsKey(field));
    var guarantees =
        mapping.collections().stream()
            .filter(collection -> collection.name().equals("guarantees"))
            .findFirst()
            .orElseThrow();
    assertThat(guarantees.target()).isEqualTo("securities_data.security_guarantees");
    assertThat(guarantees.fields())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "guaranteed_by", "guaranteedBy",
                "guarantee_nature", "guaranteeNature",
                "other_details", "otherDetails",
                "guarantee_percent", "guaranteePercent"));
  }

  // U-CON-06: a shipped version is never edited; its content hash stays as released
  @Test
  void earlierVersionsKeepTheirContentHashes() {
    assertThat(hash("nsdl-security-json-v4"))
        .isEqualTo("sha256:25c9b752270bcf3d35c50b02690118ea3eeda863b1418aff860e8a7249df535c");
    assertThat(hash("nsdl-security-mapping-v4"))
        .isEqualTo("sha256:4dcc51a3ebca50aae2f5006195fdf78156fad9daf3202ac473bb148f72debe22");
    assertThat(hash("bse-debt-bhavcopy-csv-v2"))
        .isEqualTo("sha256:019164a2c466d6dba5860bd3fed5d4b17ede1b2f298525bcd7b4223aab38bda1");
    assertThat(hash("bse-debt-bhavcopy-mapping-v2"))
        .isEqualTo("sha256:318ac15f817f7a7fc90f89bd7512c1ff1fb0d251a1a132795537f72b3e050460");
    assertThat(hash("nsdl-security-json-v5")).isNotEqualTo(hash("nsdl-security-json-v4"));
  }

  private static Map<String, String> scalarPaths(SourceContract.Json contract) {
    return contract.scalars().stream().collect(Collectors.toMap(JsonField::name, JsonField::path));
  }

  private static Map<String, String> collectionPaths(SourceContract.Json contract) {
    return contract.collections().stream()
        .collect(Collectors.toMap(JsonCollection::name, JsonCollection::path));
  }

  private static SourceContract.Json load(String name) {
    return (SourceContract.Json) new YamlContractLoader().loadSourceContract(text(name));
  }

  private static String hash(String name) {
    return ContractHash.of(bytes(name));
  }

  private static String text(String name) {
    return new String(bytes(name), StandardCharsets.UTF_8);
  }

  private static byte[] bytes(String name) {
    try (InputStream stream =
        Objects.requireNonNull(
            NsdlV5ContractTest.class.getResourceAsStream("/contracts/" + name + ".yaml"))) {
      return stream.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
