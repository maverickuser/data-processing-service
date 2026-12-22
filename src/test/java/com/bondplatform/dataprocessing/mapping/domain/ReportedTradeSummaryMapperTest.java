package com.bondplatform.dataprocessing.mapping.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.canonical.domain.CanonicalRow;
import com.bondplatform.dataprocessing.canonical.domain.CanonicalRun;
import com.bondplatform.dataprocessing.canonical.domain.CsvCanonicalizer;
import com.bondplatform.dataprocessing.canonical.domain.Disposition;
import com.bondplatform.dataprocessing.canonical.domain.IcdmContract;
import com.bondplatform.dataprocessing.contract.domain.InternalModel;
import com.bondplatform.dataprocessing.contract.domain.MappingContract;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Stage 2 of the reported-trades dataset (LLD section 26.3), on rows stage 1 produced. */
class ReportedTradeSummaryMapperTest {

  private static final ExchangeName BSE = ExchangeName.of("BSE");
  private static final CanonicalRun RUN =
      new CanonicalRun(
          JobId.parse("0b6f0a52-6b1e-4d0c-9f43-2f3a5d1c7e10"),
          1,
          LocalDate.of(2026, 10, 1),
          "data-fetch-service-artifacts",
          "runs/run_1/raw/icdm-trades/1/BSE_icdm01102026.csv",
          "bse-icdm-csv-v1",
          "bse-icdm-mapping-v1");
  private static final String HEADER =
      "Security Code,Issuer Name,Coupon (%),Maturity Date,LTP,Weighted Average Price,"
          + "Weighted Average Yield,Turnover (Rs. Lakh),ISIN No.,Face Value";
  private static final ReportedTradeSummaryMapper MAPPER =
      new ReportedTradeSummaryMapper(IcdmContract.PINNED.mapping());

  @Test
  void mapsEveryFieldOfTheRealFileWithTheManifestDateAndExchange() {
    List<CanonicalRow> rows = canonicalize(IcdmContract.fixture());

    ReportedTradeSummary first = MAPPER.map(RUN, BSE, rows.get(0)).orElseThrow();

    assertThat(first.isin()).isEqualTo(Isin.of("INE090A08UF5"));
    assertThat(first.tradeDate()).isEqualTo(TradeDate.parseIso("2026-10-01"));
    assertThat(first.exchangeName()).isEqualTo(BSE);
    assertThat(first.securityCode()).isEqualTo("667IBL28");
    assertThat(first.couponRate()).isEqualByComparingTo("6.67");
    assertThat(first.maturityDate()).isEqualTo(LocalDate.of(2028, 11, 26));
    assertThat(first.lastTradedPrice()).isEqualByComparingTo("97.9932");
    assertThat(first.weightedAveragePrice()).isEqualByComparingTo("97.99");
    assertThat(first.weightedAverageYield()).isEqualByComparingTo("7.69");
    assertThat(first.turnoverLakh()).isEqualByComparingTo("20000");
    assertThat(first.faceValue()).isEqualByComparingTo("1000000");
    assertThat(first.source())
        .isEqualTo(new SourceReference(RUN.jobId(), "BSE_icdm01102026.csv", "2"));
    assertThat(rows).hasSize(6).allMatch(row -> MAPPER.map(RUN, BSE, row).isPresent());
  }

  @Test
  void blankAndIgnoredValuesMapToNullAndQuarantinedRowsAreNotMapped() {
    List<CanonicalRow> rows =
        canonicalize(
            csv(
                "A1,ISSUER,,31/02/2028,,,,,INE090A08UF5,",
                "A2,ISSUER,7.0,01/01/2030,-1,99,7,1,INE556F08KK5,1000"));

    ReportedTradeSummary blank = MAPPER.map(RUN, BSE, rows.get(0)).orElseThrow();

    assertThat(blank.couponRate()).isNull();
    assertThat(blank.maturityDate()).isNull();
    assertThat(blank.lastTradedPrice()).isNull();
    assertThat(blank.weightedAveragePrice()).isNull();
    assertThat(blank.faceValue()).isNull();
    assertThat(rows.get(1).disposition()).isNotEqualTo(Disposition.ACCEPTED);
    assertThat(MAPPER.map(RUN, BSE, rows.get(1))).isEmpty();
  }

  @Test
  void rejectsAcceptedRowWithoutIsin() {
    CanonicalRow quarantined = canonicalize(csv("A1,ISSUER,7.0,01/01/2030,99,99,7,1,,1000")).get(0);
    CanonicalRow forced =
        new CanonicalRow(quarantined.record(), Disposition.ACCEPTED, OptionalLong.empty());

    assertThatThrownBy(() -> MAPPER.map(RUN, BSE, forced))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Accepted record 2 has no ISIN");
  }

  @Test
  void rejectsContractForAnotherTargetOrWithoutIsin() {
    MappingContract mapping = IcdmContract.PINNED.mapping();

    assertThatThrownBy(
            () ->
                new ReportedTradeSummaryMapper(
                    contract(
                        mapping, InternalModel.DAILY_MARKET_SUMMARIES, Map.of("isin", "isin"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("does not map the ISIN to reported trade summaries");
    assertThatThrownBy(
            () ->
                new ReportedTradeSummaryMapper(
                    contract(
                        mapping,
                        InternalModel.REPORTED_TRADE_SUMMARIES,
                        Map.of("security_code", "securityCode"))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static MappingContract contract(
      MappingContract real, String target, Map<String, String> fields) {
    return new MappingContract(
        real.id(),
        real.sourceContract(),
        new MappingContract.RecordMapping(target, fields),
        List.of());
  }

  private static List<CanonicalRow> canonicalize(byte[] content) {
    List<CanonicalRow> rows = new ArrayList<>();
    CsvCanonicalizer.Outcome outcome =
        new CsvCanonicalizer(IcdmContract.CONTRACT, RuleRegistry.standard())
            .canonicalize(() -> new ByteArrayInputStream(content), rows::add);
    assertThat(outcome).isInstanceOf(CsvCanonicalizer.Outcome.Completed.class);
    return rows;
  }

  private static byte[] csv(String... rows) {
    return (HEADER + "\n" + String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8);
  }
}
