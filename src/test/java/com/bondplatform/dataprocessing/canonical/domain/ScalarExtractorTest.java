package com.bondplatform.dataprocessing.canonical.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.domain.FieldPresence;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.shared.domain.ErrorCode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ScalarExtractorTest {

  private static final List<String> SCALARS =
      List.of(
          "issuer_name",
          "issuer_ownership_type",
          "instrument_type",
          "allotment_date",
          "redemption_date",
          "original_face_value",
          "total_issue_size",
          "seniority_repayment",
          "collateral_status",
          "asset_coverage_basis",
          "asset_coverage",
          "coupon_rate",
          "coupon_type",
          "listing_status",
          "security_name",
          "former_issuer_name_1",
          "former_issuer_name_2",
          "former_issuer_name_3",
          "issuer_cin",
          "issuer_nature",
          "industry_macro",
          "industry_sector",
          "industry",
          "industry_basic",
          "issue_mode",
          "tax_free",
          "income_tax_section",
          "subscription_opening_date",
          "subscription_scheduled_closing_date",
          "subscription_actual_closing_date",
          "guarantee_status",
          "redemption_type",
          "defaulted_redemption",
          "call_option_dates",
          "call_option_deadline",
          "call_option_notice",
          "call_option_price_basis",
          "put_option_dates",
          "put_option_deadline",
          "put_option_notice",
          "put_option_price_basis",
          "coupon_basis",
          "coupon_rate_text",
          "coupon_reset_text",
          "interest_frequency_text",
          "day_count_convention",
          "step_up_available",
          "step_down_available",
          "redemption_premium",
          "perpetual_in_nature",
          "instrument_description");

  private final ScalarExtractor extractor =
      new ScalarExtractor(NsdlContract.CONTRACT, RuleRegistry.standard());

  // U-JSON-01 (scalars)
  @Test
  void isinDetailsSampleYieldsIssuerScalars() {
    Map<String, @Nullable String> usable = usable(extract("INE831R08076_isin-details.json"));

    assertThat(usable)
        .containsExactlyEntriesOf(
            ordered(
                "issuer_name", "ADITYA BIRLA HOUSING FINANCE LIMITED",
                "issuer_ownership_type", "Non PSU",
                "instrument_type", "Debentures",
                "security_name",
                    "ADITYA BIRLA HOUSING FINANCE LIMITED SR SD C1 FY2019-20 8.94 NCD 08JU29"
                        + " FVRS10LAC",
                "former_issuer_name_1", "LIL INVESTMENT LIMITED",
                "issuer_cin", "U65922GJ2009PLC083779",
                "issuer_nature", "NBFC",
                "industry_macro", "Financial Services",
                "industry_sector", "Financial Services",
                "industry", "Finance",
                "industry_basic", "Housing Finance Company"));
  }

  // U-JSON-01 (scalars), U-JSON-11, U-JSON-17
  @Test
  void instrumentDetailsSampleYieldsDatesFaceValueAndCollateral() {
    List<JsonCanonicalField> fields = extract("INE831R08076_instrument-details.json");

    assertThat(usable(fields))
        .containsExactlyEntriesOf(
            ordered(
                "allotment_date", "2019-06-10",
                "redemption_date", "2029-06-08",
                "original_face_value", "1000000",
                "total_issue_size", "200",
                "seniority_repayment", "Subordinate Tier 1",
                "collateral_status", "Unsecured",
                "issue_mode", "Private Placement",
                "tax_free", "No",
                "guarantee_status", "Not guaranteed",
                "perpetual_in_nature", "No",
                "instrument_description",
                    "8.94% UNSECURED   RATED LISTED REDEEMABLE NON CONVERTIBLE SUBORDINATE TIER II"
                        + " DEBENTURES ABHFL SUB DEBT SERIES SD C1 FY2019-20. DATE OF MATURITY"
                        + " 08/06/2029."));
    assertThat(field(fields, "asset_coverage").presence()).isEqualTo(FieldPresence.NULL);
    assertThat(field(fields, "asset_coverage").validationStatus())
        .isEqualTo(ValidationStatus.PASSED);
    assertThat(field(fields, "issuer_name").presence()).isEqualTo(FieldPresence.MISSING);
  }

  // U-JSON-01 (scalars)
  @Test
  void couponSamplesYieldRateInPercentagePointsAndType() {
    assertThat(usable(extract("INE831R08076_coupon-details.json")))
        .containsEntry("coupon_rate", "8.94")
        .containsEntry("coupon_type", "Simple")
        .containsEntry("coupon_basis", "Fixed Interest")
        .containsEntry("coupon_rate_text", "8.94%")
        .containsEntry(
            "interest_frequency_text",
            "PAYABLE ANNUALLY ON 10-JUN-20, 10-JUN-21 AND SO ON TILL REDEMPTION.")
        .hasSize(5);
    assertThat(usable(extract("INE0O7U07046_coupon-details.json")))
        .containsEntry("coupon_rate", "11")
        .containsEntry("coupon_type", "Simple");
  }

  // U-JSON-01 (scalars)
  @Test
  void listingsSampleYieldsListingStatusAndRatingsSampleYieldsNoScalar() {
    assertThat(usable(extract("INE831R08076_listings.json")))
        .containsExactlyEntriesOf(ordered("listing_status", "Listed"));
    assertThat(usable(extract("INE831R08076_credit-ratings.json"))).isEmpty();
    assertThat(usable(extract("INE831R08076_redemptions.json")))
        .containsExactlyEntriesOf(
            ordered(
                "redemption_type", "Full Redemption", "defaulted_redemption", "Not applicable"));
  }

  @Test
  void returnsEverySelectedScalarInContractOrderWithItsPath() {
    List<JsonCanonicalField> fields = extract("INE831R08076_isin-details.json");

    assertThat(fields).extracting(JsonCanonicalField::name).containsExactlyElementsOf(SCALARS);
    assertThat(field(fields, "original_face_value").path())
        .isEqualTo("$.instrumentsVo.instruments.issuePrice");
  }

  // U-JSON-11
  @Test
  void faceValueFromGroupedStringEqualsFaceValueFromNumber() {
    JsonCanonicalField fromString =
        field(
            fields("{\"instrumentsVo\": {\"instruments\": {\"issuePrice\": \"10,00,000.00\"}}}"),
            "original_face_value");

    assertThat(fromString.validationStatus()).isEqualTo(ValidationStatus.PASSED);
    assertThat(fromString.normalizedValue()).isEqualTo("1000000.00");
    assertThat(new BigDecimal(Objects.requireNonNull(fromString.parsedValue())))
        .isEqualByComparingTo("1000000");
  }

  @Test
  void invalidScalarIsRejectedAloneAndTheOthersAreKept() {
    List<JsonCanonicalField> fields =
        fields(
            """
            {"issuerName": 42, "instrumentType": "Bond",
             "instrumentsVo": {"instruments": {"allotmentDate": "31-02-2019",
                                               "redemptionDate": "2029-06-08"}}}
            """);

    assertThat(field(fields, "issuer_name").errors())
        .extracting(ValidationIssue::code)
        .containsExactly(ErrorCode.INVALID_TYPE);
    assertThat(field(fields, "allotment_date").errors())
        .extracting(ValidationIssue::code)
        .containsExactly(ErrorCode.INVALID_DATE);
    assertThat(usable(fields))
        .containsExactlyEntriesOf(
            ordered("instrument_type", "Bond", "redemption_date", "2029-06-08"));
  }

  // LLD 13.7: a structural error is reported once for its path, not as absent fields
  @Test
  void scalarsBehindValueOfWrongKindFailAndThePathIsReportedOnce() {
    ScalarExtractor.ScalarExtraction extraction =
        extractor.extract(
            NsdlContract.parse(
                "{\"coupensVo\": [\"8.94\"], \"instrumentsVo\": {\"instruments\": 5},"
                    + " \"issuerName\": \"X\"}"));

    assertThat(extraction.structureIssues())
        .containsExactly(
            new StructureIssue(
                "$.instrumentsVo.instruments",
                new ValidationIssue(
                    ErrorCode.INVALID_TYPE,
                    "Expected an object at $.instrumentsVo.instruments but found number.")),
            new StructureIssue(
                "$.coupensVo",
                new ValidationIssue(
                    ErrorCode.INVALID_TYPE, "Expected an object at $.coupensVo but found array.")));
    List<JsonCanonicalField> fields = extraction.fields();
    for (String name :
        List.of("coupon_rate", "coupon_type", "allotment_date", "original_face_value")) {
      assertThat(field(fields, name).validationStatus()).isEqualTo(ValidationStatus.FAILED);
      assertThat(field(fields, name).errors()).isEmpty();
    }
    assertThat(field(fields, "collateral_status").validationStatus())
        .isEqualTo(ValidationStatus.PASSED);
    assertThat(usable(fields)).containsExactlyEntriesOf(ordered("issuer_name", "X"));
  }

  @Test
  void wellFormedSamplesHaveNoStructureIssues() {
    assertThat(
            extractor
                .extract(NsdlContract.sample("INE831R08076_instrument-details.json"))
                .structureIssues())
        .isEmpty();
  }

  private List<JsonCanonicalField> fields(String json) {
    return extractor.extract(NsdlContract.parse(json)).fields();
  }

  private List<JsonCanonicalField> extract(String sample) {
    return extractor.extract(NsdlContract.sample(sample)).fields();
  }

  private static JsonCanonicalField field(List<JsonCanonicalField> fields, String name) {
    return fields.stream().filter(field -> field.name().equals(name)).findFirst().orElseThrow();
  }

  /** Returns the usable scalars and their parsed values, in contract order. */
  private static Map<String, @Nullable String> usable(List<JsonCanonicalField> fields) {
    Map<String, @Nullable String> usable = new LinkedHashMap<>();
    fields.stream()
        .filter(JsonCanonicalField::isUsable)
        .forEach(field -> usable.put(field.name(), field.parsedValue()));
    return usable;
  }

  private static Map<String, @Nullable String> ordered(String... namesAndValues) {
    Map<String, @Nullable String> map = new LinkedHashMap<>();
    for (int i = 0; i < namesAndValues.length; i += 2) {
      map.put(namesAndValues[i], namesAndValues[i + 1]);
    }
    return map;
  }
}
