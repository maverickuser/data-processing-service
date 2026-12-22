package com.bondplatform.dataprocessing.mapping.domain;

import com.bondplatform.dataprocessing.canonical.domain.CanonicalField;
import com.bondplatform.dataprocessing.canonical.domain.CanonicalRow;
import com.bondplatform.dataprocessing.canonical.domain.CanonicalRun;
import com.bondplatform.dataprocessing.canonical.domain.Disposition;
import com.bondplatform.dataprocessing.canonical.domain.ValidationStatus;
import com.bondplatform.dataprocessing.contract.domain.InternalModel;
import com.bondplatform.dataprocessing.contract.domain.MappingContract;
import com.bondplatform.dataprocessing.publication.domain.ReportedTradeSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Turns accepted reported-trades rows into {@link ReportedTradeSummary} values, as the mapping
 * contract directs (LLD section 26.3).
 *
 * <p>The contract only renames; an internal field it does not map, or whose invalid value was
 * ignored, stays {@code null}. The trade date and exchange come from the manifest. Rows that are
 * not {@link Disposition#ACCEPTED} are not mapped.
 */
public final class ReportedTradeSummaryMapper {

  private static final String ISIN = "isin";

  private final Map<String, String> fields;

  /**
   * Creates a mapper for a reported-trades contract, whose fields {@link InternalModel} has already
   * checked against its target.
   *
   * @throws IllegalArgumentException if the contract targets another table or does not map the ISIN
   */
  public ReportedTradeSummaryMapper(MappingContract contract) {
    MappingContract.RecordMapping primary = contract.primary();
    if (!primary.target().equals(InternalModel.REPORTED_TRADE_SUMMARIES)
        || !primary.fields().containsValue(ISIN)) {
      throw new IllegalArgumentException(
          "Contract " + contract.id() + " does not map the ISIN to reported trade summaries");
    }
    this.fields = primary.fields();
  }

  /**
   * Maps one row, or returns empty when the row is not accepted.
   *
   * @param run the attempt, which gives the trade date, job and source file
   * @param exchangeName the exchange the manifest names
   */
  public Optional<ReportedTradeSummary> map(
      CanonicalRun run, ExchangeName exchangeName, CanonicalRow row) {
    if (row.disposition() != Disposition.ACCEPTED) {
      return Optional.empty();
    }
    Map<String, String> values = new HashMap<>();
    fields.forEach(
        (canonical, internal) -> {
          CanonicalField field = row.record().field(canonical);
          String parsed = field.parsedValue();
          if (field.validationStatus() == ValidationStatus.PASSED && parsed != null) {
            values.put(internal, parsed);
          }
        });
    String isin = values.get(ISIN);
    if (isin == null) {
      throw new IllegalArgumentException(
          "Accepted record " + row.record().recordNumber() + " has no ISIN");
    }
    String maturity = values.get("maturityDate");
    String key = run.sourceKey();
    return Optional.of(
        new ReportedTradeSummary(
            new Isin(isin),
            new TradeDate(run.tradeDate()),
            exchangeName,
            values.get("securityCode"),
            decimal(values.get("couponRate")),
            maturity == null ? null : LocalDate.parse(maturity),
            decimal(values.get("lastTradedPrice")),
            decimal(values.get("weightedAveragePrice")),
            decimal(values.get("weightedAverageYield")),
            decimal(values.get("turnoverLakh")),
            decimal(values.get("faceValue")),
            new SourceReference(
                run.jobId(),
                key.substring(key.lastIndexOf('/') + 1),
                Long.toString(row.record().recordNumber()))));
  }

  private static @Nullable BigDecimal decimal(@Nullable String value) {
    return value == null ? null : new BigDecimal(value);
  }
}
