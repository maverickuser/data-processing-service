package com.bondplatform.dataprocessing.canonical.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.shared.domain.ErrorCode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Test case U-CSV-15: the reported-trades file, its footer rule and the bhavcopy's unchanged. */
class ReportedTradesCsvTest {

  private static final String ROW =
      "667IBL28,ICICI BANK LIMITED,6.6700,26/11/2028,97.9932,97.9900,7.6900,20000.00,"
          + "INE090A08UF5,1000000.00";
  private static final String NOTE = "NOTE:-\"Trading price indicates price in per 100 basis\"";

  private final List<CsvRow> rows = new ArrayList<>();

  @Test
  void realFileParsesAndItsNoteRecordIsSkippedAndCounted() {
    CsvFileReader.Outcome outcome =
        CsvFileReader.read(
            new ByteArrayInputStream(IcdmContract.fixture()), IcdmContract.CONTRACT, rows::add);

    assertThat(outcome).isEqualTo(new CsvFileReader.Outcome.Completed(6, 1));
    assertThat(rows).hasSize(6);
    assertThat(rows.getFirst().recordNumber()).isEqualTo(2);
    assertThat(rows.getFirst().cells()).containsEntry("isin", new CsvCell(9, "INE090A08UF5"));
  }

  @Test
  void realFileCanonicalizesEveryRowWithAnIsoMaturityDate() {
    List<CanonicalRow> canonical = new ArrayList<>();
    CsvCanonicalizer canonicalizer =
        new CsvCanonicalizer(IcdmContract.CONTRACT, RuleRegistry.standard());

    CsvCanonicalizer.Outcome outcome =
        canonicalizer.canonicalize(
            () -> new ByteArrayInputStream(IcdmContract.fixture()), canonical::add);

    assertThat(outcome)
        .isEqualTo(new CsvCanonicalizer.Outcome.Completed(new RowCounts(6, 6, 0, 0), 1));
    CanonicalField maturity = canonical.getFirst().record().field("maturity_date");
    assertThat(maturity.parsedValue()).isEqualTo("2028-11-26");
    assertThat(canonical.getFirst().record().field("weighted_average_yield").parsedValue())
        .isEqualTo("7.6900");
    assertThat(canonical.getFirst().record().field("face_value").parsedValue())
        .isEqualTo("1000000.00");
  }

  @Test
  void badMaturityDateDropsOnlyThatValue() {
    String content = IcdmContract.HEADER + "\n" + ROW.replace("26/11/2028", "31/02/2028") + "\n";
    List<CanonicalRow> canonical = new ArrayList<>();

    CsvCanonicalizer.Outcome outcome =
        new CsvCanonicalizer(IcdmContract.CONTRACT, RuleRegistry.standard())
            .canonicalize(() -> stream(content), canonical::add);

    assertThat(outcome)
        .isEqualTo(new CsvCanonicalizer.Outcome.Completed(new RowCounts(1, 1, 0, 0), 0));
    assertThat(canonical.getFirst().record().field("maturity_date").parsedValue()).isNull();
  }

  @Test
  void severalNoteRecordsAreAllFootersAndLeadingSpaceIsTrimmed() {
    String content = IcdmContract.HEADER + "\r\n" + ROW + "\r\n\r\n  " + NOTE + "\r\n" + NOTE;

    assertThat(read(content)).isEqualTo(new CsvFileReader.Outcome.Completed(1, 2));
  }

  @Test
  void fileWithOnlyNoteAfterHeaderHasNoDataRecord() {
    assertThat(read(IcdmContract.HEADER + "\n" + NOTE + "\n"))
        .isEqualTo(rejected(ErrorCode.EMPTY_FILE, "The file has a header and no data record"));
  }

  @Test
  void noteRecordFollowedByDataRowFailsFileByCellCount() {
    assertThat(read(IcdmContract.HEADER + "\n" + ROW + "\n" + NOTE + "\n" + ROW + "\n"))
        .isEqualTo(
            rejected(ErrorCode.MALFORMED_CSV, "Record 3 has 1 cells, but the header has 10"));
  }

  @Test
  void oneCellRecordThatIsNotNoteStillFailsFile() {
    assertThat(read(IcdmContract.HEADER + "\n" + ROW + "\nTRAILER\n"))
        .isEqualTo(
            rejected(ErrorCode.MALFORMED_CSV, "Record 3 has 1 cells, but the header has 10"));
  }

  @Test
  void shortDataRecordBeforeNoteStillFailsFile() {
    assertThat(read(IcdmContract.HEADER + "\n" + ROW + "\n1,2\n" + NOTE + "\n"))
        .isEqualTo(
            rejected(ErrorCode.MALFORMED_CSV, "Record 3 has 2 cells, but the header has 10"));
  }

  @Test
  void trailingNoteRecordWithTwoCellsIsNoFooterAndFailsFile() {
    assertThat(read(IcdmContract.HEADER + "\n" + ROW + "\nNOTE:-a,b\n"))
        .isEqualTo(
            rejected(ErrorCode.MALFORMED_CSV, "Record 3 has 2 cells, but the header has 10"));
  }

  @Test
  void noteRecordWithNulCharacterFailsFile() {
    assertThat(read(IcdmContract.HEADER + "\n" + ROW + "\nNOTE:-a\0b\n"))
        .isEqualTo(rejected(ErrorCode.MALFORMED_CSV, "Record 3 has a NUL character (U+0000)"));
  }

  @Test
  void bhavcopyStillFailsFileEndingWithOneCellRecord() {
    String content = BhavcopyContract.HEADER + "\n1,N1,INE1,1,1,1,1,1,1,1,1,1,x\n" + NOTE + "\n";

    CsvFileReader.Outcome outcome =
        CsvFileReader.read(stream(content), BhavcopyContract.CONTRACT, rows::add);

    assertThat(outcome)
        .isEqualTo(
            rejected(ErrorCode.MALFORMED_CSV, "Record 3 has 1 cells, but the header has 13"));
  }

  @Test
  void badCouponAndYieldDropOnlyThoseValuesWhileNegativePriceQuarantinesRow() {
    String badValues = ROW.replace("6.6700", "abc").replace("7.6900", "n/a");
    String negativePrice = ROW.replace("97.9900", "-1.00").replace("INE090A08UF5", "INE000A08001");

    List<CanonicalRow> canonical = new ArrayList<>();
    CsvCanonicalizer.Outcome outcome =
        new CsvCanonicalizer(IcdmContract.CONTRACT, RuleRegistry.standard())
            .canonicalize(
                () -> stream(IcdmContract.HEADER + "\n" + badValues + "\n" + negativePrice + "\n"),
                canonical::add);

    assertThat(outcome)
        .isEqualTo(new CsvCanonicalizer.Outcome.Completed(new RowCounts(2, 1, 1, 0), 0));
    CanonicalRecord kept = canonical.getFirst().record();
    assertThat(kept.field("coupon_rate").parsedValue()).isNull();
    assertThat(kept.field("weighted_average_yield").parsedValue()).isNull();
    assertThat(kept.field("isin").parsedValue()).isEqualTo("INE090A08UF5");
    assertThat(canonical.get(1).disposition()).isEqualTo(Disposition.QUARANTINED_INVALID);
  }

  @Test
  void duplicateIsinKeepsTheLastValidRow() {
    String later = ROW.replace("97.9900", "98.0000");
    List<CanonicalRow> canonical = new ArrayList<>();

    CsvCanonicalizer.Outcome outcome =
        new CsvCanonicalizer(IcdmContract.CONTRACT, RuleRegistry.standard())
            .canonicalize(
                () -> stream(IcdmContract.HEADER + "\n" + ROW + "\n" + later + "\n"),
                canonical::add);

    assertThat(outcome)
        .isEqualTo(new CsvCanonicalizer.Outcome.Completed(new RowCounts(2, 1, 0, 1), 0));
    assertThat(canonical.get(0).disposition()).isEqualTo(Disposition.QUARANTINED_SUPERSEDED);
    assertThat(canonical.get(1).record().field("weighted_average_price").parsedValue())
        .isEqualTo("98.0000");
  }

  @Test
  void slashDateBecomesIsoThroughTheContract() {
    List<CanonicalRow> canonical = new ArrayList<>();

    new CsvCanonicalizer(IcdmContract.CONTRACT, RuleRegistry.standard())
        .canonicalize(
            () -> stream(IcdmContract.HEADER + "\n" + ROW.replace("26/11/2028", "01/12/2027")),
            canonical::add);

    assertThat(canonical.getFirst().record().field("maturity_date").parsedValue())
        .isEqualTo("2027-12-01");
  }

  @Test
  void missingSelectedHeaderFailsTheFile() {
    String content = IcdmContract.HEADER.replace("LTP", "Last") + "\n" + ROW + "\n";

    assertThat(read(content))
        .isInstanceOfSatisfying(
            CsvFileReader.Outcome.Rejected.class,
            rejected ->
                assertThat(rejected.rejection().code())
                    .isEqualTo(ErrorCode.REQUIRED_HEADER_MISSING));
  }

  private CsvFileReader.Outcome read(String content) {
    return CsvFileReader.read(stream(content), IcdmContract.CONTRACT, rows::add);
  }

  private static ByteArrayInputStream stream(String content) {
    return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
  }

  private static CsvFileReader.Outcome rejected(ErrorCode code, String detail) {
    return new CsvFileReader.Outcome.Rejected(new FileRejection(code, detail));
  }
}
