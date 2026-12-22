package com.bondplatform.dataprocessing.contract.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.canonical.domain.IcdmContract;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.domain.ContractFormatException;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.FieldResult;
import com.bondplatform.dataprocessing.contract.domain.InternalModel;
import com.bondplatform.dataprocessing.contract.domain.MappingContract;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.contract.domain.SourceContract;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Test case U-CON-07: the reported-trades contracts, the footer key and slashDateToDash. */
class ReportedTradesContractTest {

  private static final String SOURCE =
      """
      id: sample-csv
      version: v1
      dataset: urn:bond-platform:dataset:sample
      format: csv
      file:
        maxBytes: 100
        footer: %s
      fields:
        isin: { header: ISIN No., type: text, requiredValue: true, normalize: [trim, uppercase] }
      duplicates:
        key: isin
      """;

  private final YamlContractLoader loader = new YamlContractLoader();
  private final RuleRegistry registry = RuleRegistry.standard();

  @Test
  void theReportedTradesContractsLoadAndValidate() {
    SourceContract.Csv source = IcdmContract.CONTRACT;
    MappingContract mapping = IcdmContract.PINNED.mapping();

    assertThat(source.footer()).isEqualTo(SourceContract.FooterRule.BSE_NOTE);
    assertThat(source.id().name()).isEqualTo("bse-icdm-csv-v1");
    assertThat(mapping.primary().target()).isEqualTo(InternalModel.REPORTED_TRADE_SUMMARIES);
    assertThat(mapping.securityFields()).isEmpty();
    assertThat(new ContractValidator(registry).problemsIn(mapping, source)).isEmpty();
  }

  @Test
  void bhavcopyContractHasNoFooterRule() {
    SourceContract.Csv bhavcopy =
        (SourceContract.Csv)
            loader.loadSourceContract(read("/contracts/bse-debt-bhavcopy-csv-v3.yaml"));

    assertThat(bhavcopy.footer()).isNull();
  }

  @Test
  void footerNamingBseNoteLoads() {
    SourceContract.Csv contract =
        (SourceContract.Csv) loader.loadSourceContract(SOURCE.formatted("bseNote"));

    assertThat(contract.footer()).isEqualTo(SourceContract.FooterRule.BSE_NOTE);
  }

  @Test
  void unknownFooterNameFailsStartup() {
    assertThatThrownBy(() -> loader.loadSourceContract(SOURCE.formatted("dropLastLine")))
        .isInstanceOf(ContractFormatException.class)
        .hasMessageContaining("file.footer");
  }

  @Test
  void mappingOfAnotherDatasetCannotTargetTheReportedTradesTable() {
    String mapping =
        """
        id: bse-debt-bhavcopy-mapping
        version: v3
        sourceContract: bse-debt-bhavcopy-csv-v3
        target: securities_data.security_reported_trade_summaries
        fields:
          isin: isin
        """;
    SourceContract bhavcopy =
        loader.loadSourceContract(read("/contracts/bse-debt-bhavcopy-csv-v3.yaml"));

    assertThat(
            new ContractValidator(registry)
                .problemsIn(loader.loadMappingContract(mapping), bhavcopy))
        .anyMatch(problem -> problem.contains("fields target must be"));
  }

  @Test
  void slashDateToDashChangesOnlyDayMonthYearText() {
    var normalizer = registry.normalizerFor(List.of("slashDateToDash"));

    assertThat(normalizer.normalize("26/11/2028")).isEqualTo(valid("26-11-2028"));
    assertThat(normalizer.normalize("2028-11-26")).isEqualTo(valid("2028-11-26"));
    assertThat(normalizer.normalize("26-11-2028")).isEqualTo(valid("26-11-2028"));
    assertThat(normalizer.normalize("6/11/2028")).isEqualTo(valid("6/11/2028"));
    assertThat(normalizer.normalize("26/11/28")).isEqualTo(valid("26/11/28"));
    assertThat(normalizer.normalize("x26/11/2028")).isEqualTo(valid("x26/11/2028"));
  }

  @Test
  void unknownRuleInTheDateFieldFailsStartup() {
    assertThatThrownBy(() -> registry.normalizerFor(List.of("trim", "slashDateToDashes")))
        .hasMessage("No normalizer named 'slashDateToDashes'");
  }

  private static FieldResult<String> valid(String text) {
    return new FieldResult.Valid<>(text);
  }

  private static String read(String resource) {
    try (var stream = ReportedTradesContractTest.class.getResourceAsStream(resource)) {
      return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
