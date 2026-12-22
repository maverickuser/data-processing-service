package com.bondplatform.dataprocessing.canonical.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.shared.domain.ErrorCode;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsonCanonicalizerTest {

  private static final Isin ISIN = Isin.of("INE831R08076");

  private final JsonCanonicalizer canonicalizer =
      new JsonCanonicalizer(NsdlContract.CONTRACT, RuleRegistry.standard());

  // U-JSON-01, U-JSON-02: every path is applied to every file, whatever its name
  @ParameterizedTest
  @ValueSource(
      strings = {
        "INE831R08076_isin-details.json",
        "INE831R08076_instrument-details.json",
        "INE831R08076_coupon-details.json",
        "INE831R08076_credit-ratings.json",
        "INE831R08076_listings.json",
        "INE831R08076_redemptions.json"
      })
  void everySampleIsReadWithoutErrorsOrWarnings(String fileName) {
    JsonFileCanonical.Read read = read(NsdlContract.sample(fileName));

    assertThat(read.scalars()).hasSize(NsdlContract.CONTRACT.scalars().size());
    assertThat(read.structureIssues()).isEmpty();
    assertThat(read.warnings()).isEmpty();
    assertThat(read.scalars()).allMatch(field -> field.errors().isEmpty());
    assertThat(read.entries())
        .allMatch(
            entry ->
                entry.disposition() == EntryDisposition.ACCEPTED
                    || entry.collection().equals("guarantees"));
    assertThat(read.hasUsableData()).isTrue();
  }

  // U-JSON-02, U-JSON-19: an NSDL error body in place of a redemptions file selects nothing
  @Test
  void fileWithoutSelectedPathsHasNoUsableDataAndNoError() {
    JsonFileCanonical.Read read =
        read(NsdlContract.parse("{\"status\": \"FAILED\", \"message\": \"No data found\"}"));

    assertThat(read.hasUsableData()).isFalse();
    assertThat(read.entries()).isEmpty();
    assertThat(read.structureIssues()).isEmpty();
    assertThat(read.scalars()).allMatch(field -> field.errors().isEmpty());
  }

  @Test
  void onlyAcceptedEntriesOrValidScalarsAreUsable() {
    assertThat(
            read(NsdlContract.parse("{\"listingDetails\": [{\"exchangeName\": \"-\"}]}"))
                .hasUsableData())
        .isFalse();
    assertThat(
            read(NsdlContract.parse("{\"listingDetails\": [{\"exchangeName\": \"BSE\"}]}"))
                .hasUsableData())
        .isTrue();
  }

  // U-JSON-07
  @Test
  void malformedFileIsSkippedWithOneError() {
    assertThat(
            canonicalizer.canonicalize(
                ISIN,
                new JsonRead.Malformed("The file is not well-formed JSON at line 1, column 7")))
        .isEqualTo(
            new JsonFileCanonical.Skipped(
                new ValidationIssue(
                    ErrorCode.MALFORMED_JSON,
                    "The file is not well-formed JSON at line 1, column 7.")));
  }

  // U-JSON-06
  @Test
  void payloadIsinThatDiffersIsOnlyWarned() {
    JsonFileCanonical.Read read =
        read(NsdlContract.parse("{\"isin\": \" ine999a01011 \", \"issuerName\": \"Acme\"}"));

    assertThat(read.warnings())
        .containsExactly(
            "The payload ISIN INE999A01011 differs from the file name's ISIN INE831R08076;"
                + " the file name's is used.");
    assertThat(read.structureIssues()).isEmpty();
    assertThat(read.scalars()).allMatch(field -> field.errors().isEmpty());
    assertThat(read.hasUsableData()).isTrue();
  }

  // U-JSON-06
  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"isin\": \"ine831r08076 \"}",
        "{\"isin\": null}",
        "{\"isin\": \"-\"}",
        "{\"isin\": 42}",
        "{}",
        "[]"
      })
  void matchingOrUnusablePayloadIsinGivesNoWarning(String json) {
    assertThat(read(NsdlContract.parse(json)).warnings()).isEmpty();
  }

  @Test
  void structureIssuesFromScalarsAndCollectionsAreCombined() {
    JsonFileCanonical.Read read =
        read(NsdlContract.parse("{\"coupensVo\": \"x\", \"listingDetails\": 3}"));

    assertThat(read.structureIssues())
        .extracting(StructureIssue::path)
        .containsExactly("$.coupensVo", "$.listingDetails");
  }

  @Test
  void rootThatIsNotAnObjectIsOneStructureIssue() {
    JsonFileCanonical.Read read = read(NsdlContract.parse("[1, 2]"));

    assertThat(read.structureIssues())
        .containsExactly(
            new StructureIssue(
                "$",
                new ValidationIssue(
                    ErrorCode.INVALID_TYPE, "Expected an object at $ but found array.")));
    assertThat(read.hasUsableData()).isFalse();
    assertThat(read.entries()).isEqualTo(List.of());
  }

  // U-JSON-22: a withheld field's errors carry no raw value; the canonical field keeps it
  @Test
  void errorsOfWithheldFieldsCarryNoRawValueWhileTheCanonicalFieldKeepsIt() {
    JsonFileCanonical.Read read =
        WithheldGuaranteeContract.canonical(WithheldGuaranteeContract.INVALID_ENTRY);
    JsonFileEvidence evidence =
        WithheldGuaranteeContract.evidence(WithheldGuaranteeContract.INVALID_ENTRY);

    JsonCollectionEntry entry = read.entries().getFirst();
    assertThat(entry.disposition()).isEqualTo(EntryDisposition.SKIPPED);
    assertThat(entry.fields())
        .extracting(
            JsonCanonicalField::name,
            field -> field.rawValue().kindName(),
            JsonCanonicalField::rawValueWithheld,
            field -> field.errors().getFirst().code())
        .containsExactly(
            tuple("guaranteed_by", "object", true, ErrorCode.INVALID_TYPE),
            tuple("guarantee_nature", "number", true, ErrorCode.INVALID_TYPE),
            tuple("other_details", "array", true, ErrorCode.INVALID_TYPE),
            tuple("guarantee_percent", "string", false, ErrorCode.INVALID_DECIMAL));
    assertThat(entry.fields().getFirst().rawValue().toJson())
        .as("the canonical line keeps the value")
        .contains("{\"name\":\"Ramesh Kumar Sharma\"}");

    List<JsonRejection.Issue> issues = evidence.rejections().getFirst().issues();
    assertThat(issues)
        .extracting(JsonRejection.Issue::field, issue -> issue.rawValue().toJson())
        .containsExactly(
            tuple("guaranteed_by", Optional.empty()),
            tuple("guarantee_nature", Optional.empty()),
            tuple("other_details", Optional.empty()),
            tuple("guarantee_percent", Optional.of("\"abc\"")));
    assertThat(issues)
        .extracting(issue -> issue.issue().message())
        .noneMatch(message -> message.contains("Ramesh") || message.contains("4242"));
  }

  // U-JSON-22: a valid value of a withheld field is read as any other
  @Test
  void withheldValueThatPassesIsKeptAsAnyOther() {
    JsonFileCanonical.Read read =
        WithheldGuaranteeContract.canonical(
            """
            {"instrumentsVo": {"instruments": {"creditEnhancement": {"guaranteeDetails": [
              {"guaranteedBy": " Acme Ltd ", "guaranteeNature": "Corporate",
               "guaranteePercent": 100}]}}}}
            """);

    JsonCollectionEntry entry = read.entries().getFirst();
    assertThat(entry.disposition()).isEqualTo(EntryDisposition.ACCEPTED);
    assertThat(entry.fields())
        .extracting(JsonCanonicalField::name, JsonCanonicalField::parsedValue)
        .containsExactly(
            tuple("guaranteed_by", "Acme Ltd"),
            tuple("guarantee_nature", "Corporate"),
            tuple("other_details", null),
            tuple("guarantee_percent", "100"));
  }

  private JsonFileCanonical.Read read(JsonValue root) {
    return (JsonFileCanonical.Read) canonicalizer.canonicalize(ISIN, new JsonRead.Parsed(root));
  }
}
