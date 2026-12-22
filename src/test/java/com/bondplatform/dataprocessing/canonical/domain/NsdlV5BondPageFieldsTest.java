package com.bondplatform.dataprocessing.canonical.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.shared.domain.ErrorCode;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Test cases U-JSON-18 to U-JSON-21 (decision 0022): the NSDL v5 fields, read with the real
 * contract from the sanitised six-file set of {@code INE999Z07012}.
 */
class NsdlV5BondPageFieldsTest {

  private static final Isin ISIN = Isin.of("INE999Z07012");
  private static final String INSTRUMENT_DETAILS = "INE999Z07012_instrument-details.json";
  private static final String REDEMPTIONS = "INE999Z07012_redemptions.json";

  private final JsonCanonicalizer canonicalizer =
      new JsonCanonicalizer(NsdlContract.CONTRACT, RuleRegistry.standard());

  // U-JSON-18
  @Test
  void isinDetailsGiveNamesIndustryAndIssuerNatureTrimmed() {
    Map<String, @Nullable String> usable = usable(read("INE999Z07012_isin-details.json"));

    assertThat(usable)
        .containsEntry("security_name", "SAMPLE HOUSING FINANCE LIMITED TR-I SR-V 9.4 NCD 12JL28")
        .containsEntry("former_issuer_name_1", "SAMPLE INVESTMENT LIMITED")
        .containsEntry("former_issuer_name_2", "SAMPLE CAPITAL LIMITED")
        .containsEntry("former_issuer_name_3", "SAMPLE HOLDINGS LIMITED")
        .containsEntry("issuer_cin", "U65922XX2009PLC000001")
        .containsEntry("issuer_nature", "NBFC")
        .containsEntry("industry_macro", "Financial Services")
        .containsEntry("industry_sector", "Financial Services")
        .containsEntry("industry", "Finance")
        .containsEntry("industry_basic", "Housing Finance Company");
  }

  // U-JSON-18
  @Test
  void instrumentDetailsGiveIssueModeTaxSubscriptionDatesAndGuaranteeStatus() {
    Map<String, @Nullable String> usable = usable(read(INSTRUMENT_DETAILS));

    assertThat(usable)
        .containsEntry("issue_mode", "Private Placement (EBP)")
        .containsEntry("tax_free", "Yes")
        .containsEntry("income_tax_section", "Under Section 10(15)(iv)(h)")
        .containsEntry("subscription_opening_date", "2019-06-03")
        .containsEntry("subscription_scheduled_closing_date", "2019-06-07")
        .containsEntry("subscription_actual_closing_date", "2019-06-07")
        .containsEntry("guarantee_status", "Guaranteed");
  }

  // U-JSON-18: a dash is no value for a date, and nothing is erased
  @Test
  void dashDatesAndNullTextAreNoValue() {
    Map<String, @Nullable String> usable = usable(read("INE831R08076_instrument-details.json"));

    assertThat(usable)
        .doesNotContainKeys(
            "subscription_opening_date",
            "subscription_scheduled_closing_date",
            "subscription_actual_closing_date",
            "income_tax_section");
  }

  // U-JSON-18: the redemptions file's two scalars
  @Test
  void redemptionsGiveRedemptionTypeAndDefaultedRedemption() {
    assertThat(usable(read(REDEMPTIONS)))
        .containsEntry("redemption_type", "Full Redemption")
        .containsEntry("defaulted_redemption", "Not applicable");
  }

  // U-JSON-19
  @Test
  void optionTextsAreStoredAsSentAndTrimmed() {
    assertThat(usable(read(REDEMPTIONS)))
        .containsEntry("call_option_dates", "NA;NA;NA;As per Term Sheet")
        .containsEntry("call_option_price_basis", "At par")
        .containsEntry("call_option_deadline", "30 days before the call date")
        .containsEntry("call_option_notice", "Nil")
        .containsEntry("put_option_dates", "12-07-2026")
        .containsEntry("put_option_notice", "Not Applicable")
        .doesNotContainKeys("put_option_price_basis", "put_option_deadline");
  }

  // U-JSON-19: redemptionDate and additionalDetails of an option are not selected
  @Test
  void optionRedemptionDateAndAdditionalDetailsAreNotSelected() {
    List<JsonCanonicalField> scalars = read(REDEMPTIONS).scalars();

    assertThat(scalars)
        .extracting(JsonCanonicalField::path)
        .noneMatch(
            path -> path.matches("\\$\\.(call|put)Option\\.(redemptionDate|additionalDetails)"));
  }

  // U-JSON-19: an NSDL error body in place of the file updates nothing and raises no error
  @Test
  void nsdlErrorBodyUpdatesNothing() {
    JsonFileCanonical.Read read =
        (JsonFileCanonical.Read)
            canonicalizer.canonicalize(
                ISIN,
                new JsonRead.Parsed(
                    NsdlContract.parse(
                        "{\"status\": \"FAILED\", \"message\": \"No redemption data\"}")));

    assertThat(read.hasUsableData()).isFalse();
    assertThat(read.structureIssues()).isEmpty();
    assertThat(read.scalars()).allMatch(field -> field.errors().isEmpty());
  }

  // U-JSON-20
  @Test
  void eachNamedGuaranteeIsOneEntryAndTheAllNullEntryIsSkippedWithoutError() {
    List<JsonCollectionEntry> guarantees = guarantees(read(INSTRUMENT_DETAILS));

    assertThat(guarantees).hasSize(3);
    assertThat(guarantees.get(0).disposition()).isEqualTo(EntryDisposition.ACCEPTED);
    assertThat(usable(guarantees.get(0)))
        .containsEntry("guaranteed_by", "SAMPLE HOLDINGS LIMITED")
        .containsEntry("guarantee_nature", "Corporate")
        .containsEntry("other_details", "Unconditional and irrevocable")
        .containsEntry("guarantee_percent", "100.0");
    assertThat(usable(guarantees.get(1)))
        .containsEntry("guaranteed_by", "Test Person One")
        .containsEntry("guarantee_nature", "Personal")
        .containsEntry("guarantee_percent", "50")
        .doesNotContainKey("other_details");
    assertThat(guarantees.get(2).disposition()).isEqualTo(EntryDisposition.SKIPPED);
    assertThat(guarantees.get(2).fields()).allMatch(field -> field.errors().isEmpty());
  }

  // U-JSON-20
  @Test
  void guaranteeWithOnlyOtherDetailsIsKept() {
    JsonCollectionEntry entry =
        guarantees(
                read(
                    guaranteeFile(
                        "{\"guaranteedBy\": null, \"guaranteeNature\": \"-\","
                            + " \"otherDetails\": \"Letter of comfort\","
                            + " \"guaranteePercent\": null}")))
            .getFirst();

    assertThat(entry.disposition()).isEqualTo(EntryDisposition.ACCEPTED);
    assertThat(usable(entry))
        .containsExactlyEntriesOf(Map.of("other_details", "Letter of comfort"));
  }

  // U-JSON-20: a number for guaranteedBy fails that field only
  @Test
  void numberForGuarantorNameFailsThatFieldOnly() {
    JsonCollectionEntry entry =
        guarantees(
                read(
                    guaranteeFile(
                        "{\"guaranteedBy\": 42, \"guaranteeNature\": \"Corporate\","
                            + " \"otherDetails\": null, \"guaranteePercent\": 25}")))
            .getFirst();

    assertThat(field(entry, "guaranteed_by").errors())
        .extracting(ValidationIssue::code)
        .containsExactly(ErrorCode.INVALID_TYPE);
    assertThat(field(entry, "guaranteed_by").rawValueWithheld()).isTrue();
    assertThat(usable(entry))
        .containsEntry("guarantee_nature", "Corporate")
        .containsEntry("guarantee_percent", "25")
        .doesNotContainKey("guaranteed_by");
  }

  // U-JSON-21
  @Test
  void placeholdersAreStoredAsSentAndNoValueSetErasesNothing() {
    Map<String, @Nullable String> sent =
        usable(
            read(
                "{\"instrumentsVo\": {\"instruments\": {\"taxFree\": \"NA\","
                    + " \"incomeTaxSection\": \"Nil\","
                    + " \"modeOfIssue\": \"Not Applicable\"}}, \"redemptionType\": \"NA\"}"));
    Map<String, @Nullable String> noValue =
        usable(
            read(
                "{\"instrumentsVo\": {\"instruments\": {\"taxFree\": \"-\","
                    + " \"incomeTaxSection\": \"N.A.\", \"modeOfIssue\": \"  \"}},"
                    + " \"redemptionType\": null}"));

    assertThat(sent)
        .containsEntry("tax_free", "NA")
        .containsEntry("income_tax_section", "Nil")
        .containsEntry("issue_mode", "Not Applicable")
        .containsEntry("redemption_type", "NA");
    assertThat(noValue).isEmpty();
  }

  private JsonFileCanonical.Read read(String fileOrJson) {
    JsonValue parsed =
        fileOrJson.startsWith("{")
            ? NsdlContract.parse(fileOrJson)
            : NsdlContract.sample(fileOrJson);
    return (JsonFileCanonical.Read) canonicalizer.canonicalize(ISIN, new JsonRead.Parsed(parsed));
  }

  private static String guaranteeFile(String entry) {
    return "{\"instrumentsVo\": {\"creditEnhancement\": {\"guaranteeDetails\": [" + entry + "]}}}";
  }

  private static List<JsonCollectionEntry> guarantees(JsonFileCanonical.Read read) {
    return read.entries().stream()
        .filter(entry -> entry.collection().equals("guarantees"))
        .toList();
  }

  private static JsonCanonicalField field(JsonCollectionEntry entry, String name) {
    return entry.fields().stream()
        .filter(field -> field.name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  private static Map<String, @Nullable String> usable(JsonFileCanonical.Read read) {
    return usable(read.scalars());
  }

  private static Map<String, @Nullable String> usable(JsonCollectionEntry entry) {
    return usable(entry.fields());
  }

  private static Map<String, @Nullable String> usable(List<JsonCanonicalField> fields) {
    Map<String, @Nullable String> usable = new LinkedHashMap<>();
    fields.stream()
        .filter(JsonCanonicalField::isUsable)
        .forEach(field -> usable.put(field.name(), field.parsedValue()));
    return usable;
  }
}
