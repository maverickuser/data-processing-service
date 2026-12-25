package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondPageFacts;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.FaceValueBasis;
import com.bondplatform.dataprocessing.screener.domain.Guarantor;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFacts;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.OptionTerms;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.PurchaseSums;
import com.bondplatform.dataprocessing.screener.domain.ScheduleNote;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldCompounding;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.QueryTimeoutException;

/**
 * Test case U-SCR-19, decisions 0014 and 0016: the bond details use case joins the copy's row with
 * the per-ISIN read (LLD section 20.12), and derives the price age, the thin-trading flag, the
 * outstanding face value and the purchase sums from them.
 */
class GetScreenerBondDetailTest {

  private static final BondDetailFacts FACTS =
      new BondDetailFacts(
          LocalDate.parse("2020-06-10"),
          new BigDecimal("1000"),
          "Principal and interest",
          new BigDecimal("125.5"),
          List.of(new BondDetailFacts.CollateralAsset("Receivables", "Book debts", null)),
          List.of(
              new StoredCashFlow(
                  "Full Redemption",
                  AS_OF.plusYears(1),
                  null,
                  new BigDecimal("1090"),
                  null,
                  Instant.parse("2026-01-01T00:00:00Z"))),
          null,
          BondPageFacts.NONE,
          List.of(),
          null);

  private final List<Isin> reads = new ArrayList<>();

  /** Test case U-SCR-41: no price basis for a version 1 record or without a record. */
  @Test
  void versionOneRecordAndNoRecordCarryNoPriceBasis() {
    BondYield v1 =
        new BondYield(
            1,
            LocalDate.parse("2026-11-30"),
            null,
            null,
            null,
            null,
            null,
            PriceBasis.DIRTY,
            PriceBasisSource.SOURCE,
            YieldFigure.absent(YieldReason.NO_PRICE),
            YieldFigure.absent(YieldReason.NO_PRICE),
            YieldFigure.absent(YieldReason.NO_PRICE),
            Instant.parse("2026-11-27T12:00:00Z"));

    assertThat(v1.priceBasis()).isNull();
    assertThat(v1.priceBasisSource()).isNull();
    assertThat(BondYield.notYetComputed().priceBasis()).isNull();
    assertThat(BondYield.notYetComputed().priceBasisSource()).isNull();
  }

  @Test
  void joinsTheCopysRowWithTheStoredDetailsAndWorksOutTheTables() {
    ScreenerBond bond = row(isin(1), "Acme", "CRISIL AA", "9", "1001", AS_OF.plusYears(1), 4);
    ScreenerBond sibling = row(isin(2), "Acme", null, null, null, null, 6);
    GetScreenerBondDetail useCase = useCase(List.of(bond, sibling));

    BondDetail detail = useCase.find(bond.isin(), 2).orElseThrow();

    assertThat(reads).containsExactly(bond.isin());
    assertThat(detail.latestTradeDate()).isEqualTo(ANCHOR);
    assertThat(detail.asOfDate()).isEqualTo(AS_OF);
    assertThat(detail.bond()).isEqualTo(bond);
    assertThat(detail.issueDate()).isEqualTo(LocalDate.parse("2020-06-10"));
    assertThat(detail.securityCover())
        .isEqualTo(new BondDetail.SecurityCover(new BigDecimal("125.5"), "Principal and interest"));
    assertThat(detail.collateralAssets()).hasSize(1);
    assertThat(detail.trading().issuerBondCount()).isEqualTo(2);
    assertThat(detail.trading().periods().getFirst().issuer()).isEqualTo(BigInteger.TEN);
    assertThat(detail.cashFlows().quantity()).isEqualTo(2);
    assertThat(detail.cashFlows().totalForQuantity().total()).isEqualByComparingTo("2180");
    assertThat(detail.cashFlows().totalForQuantity().interest()).isEqualByComparingTo("180");
  }

  // U-SCR-62 (decision 0038): the note, the labelled row and totals all follow the per-bond read
  @Test
  void noteAndRepairedPaymentsComeFromTheReadOfTheBond() {
    ScreenerBond bond = row("INE831R08076", "ISSUER", null, "8", "100", AS_OF.plusYears(2), 1);
    LocalDate due = AS_OF.plusYears(1);
    ScheduleRepair repair =
        new ScheduleRepair(
            1,
            List.of(
                new ScheduleRepair.Adjustment(
                    due,
                    ScheduleRepair.AdjustmentCode.MISSING_COUPON_ADDED,
                    null,
                    new BigDecimal("80"),
                    null,
                    null,
                    365,
                    new BigDecimal("8"))),
            null);
    BondDetailFacts facts =
        new BondDetailFacts(
            null,
            new BigDecimal("1000"),
            null,
            null,
            List.of(),
            List.of(),
            null,
            BondPageFacts.NONE,
            List.of(),
            repair);

    BondDetail detail = detailOf(bond, facts);

    assertThat(detail.bond().scheduleNote()).isEqualTo(ScheduleNote.of(repair, AS_OF));
    assertThat(detail.cashFlows().payments())
        .singleElement()
        .satisfies(payment -> assertThat(payment.repair()).isNotNull());
    assertThat(detail.cashFlows().totalPerBond().total()).isEqualByComparingTo("80");
    assertThat(detail.purchase().youReceive()).isEqualByComparingTo("80");
  }

  @Test
  void bondOutsideTheCopyHasNoDetailsAndNothingIsRead() {
    GetScreenerBondDetail useCase =
        useCase(List.of(row(isin(1), "Acme", null, null, null, null, 0)));

    assertThat(useCase.find(Isin.of(isin(9)), 1)).isEmpty();
    assertThat(reads).isEmpty();
  }

  @Test
  void unsecuredBondShowsNoCollateralAssetsAndMissingCoverIsNull() {
    ScreenerBond unsecured = withBacking(row(isin(3), "Acme", null, null, null, null, 0));
    BondDetailFacts withoutCover =
        new BondDetailFacts(
            null,
            null,
            "basis",
            null,
            FACTS.collateralAssets(),
            List.of(),
            null,
            BondPageFacts.NONE,
            List.of(),
            null);
    SettableHolder holder = new SettableHolder(copy(List.of(unsecured)));
    GetScreenerBondDetail useCase = detailUseCase(holder, (isin, tradeDate) -> withoutCover);

    Optional<BondDetail> detail = useCase.find(unsecured.isin(), 1);

    assertThat(detail).isPresent();
    assertThat(detail.get().collateralAssets()).isEmpty();
    assertThat(detail.get().securityCover()).isNull();
    assertThat(detail.get().cashFlows().payments()).isEmpty();
    // Decision 0016: nothing gives a face value or a price, so neither is made up
    assertThat(detail.get().outstandingFaceValue()).isNull();
    assertThat(detail.get().purchase()).isEqualTo(new PurchaseSums(null, null, null, null));
  }

  /** Decision 0016: the derived values come from the row and the same single read. */
  @Test
  void derivesThePriceAgeThinTradingFaceValueAndPurchaseSums() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, "101.25", AS_OF.plusYears(1), 4);

    BondDetail detail = useCase(List.of(bond)).find(bond.isin(), 2).orElseThrow();

    assertThat(reads).containsExactly(bond.isin());
    assertThat(detail.lastTradeAge()).isEqualTo(new DataAge(3, false));
    assertThat(detail.thinlyTraded()).isFalse();
    assertThat(detail.outstandingFaceValue())
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("1000"), FaceValueBasis.ORIGINAL_FACE_VALUE, null));
    PurchaseSums purchase = detail.purchase();
    assertThat(purchase.youPay()).isEqualByComparingTo("202.50");
    assertThat(purchase.youReceive()).isEqualByComparingTo("2180");
    assertThat(purchase.youEarn()).isEqualByComparingTo("1977.50");
    assertThat(purchase.youGetBack())
        .isEqualTo(
            new PurchaseSums.GetBack(PurchaseSums.Comparison.MORE, new BigDecimal("1977.50")));
  }

  /** Decision 0016: thinly traded exactly when the row's 3M volume is 0, whatever the others. */
  @Test
  void thinlyTradedExactlyWhenNoUnitTradedOverThreeMonths() {
    ScreenerBond none = withThreeMonthVolume(row(isin(1), null, null, null, null, null, 5), 0);
    ScreenerBond one = withThreeMonthVolume(row(isin(2), null, null, null, null, null, 0), 1);
    GetScreenerBondDetail useCase = useCase(List.of(none, one));

    assertThat(useCase.find(none.isin(), 1).orElseThrow().thinlyTraded()).isTrue();
    assertThat(useCase.find(one.isin(), 1).orElseThrow().thinlyTraded()).isFalse();
  }

  /** Decision 0016: without a stored original face value, the last trade's face value is used. */
  @Test
  void lastTradeFaceValueIsUsedWhenNoOtherRuleGivesOne() {
    ScreenerBond bond = withLastTrade(row(isin(1), null, null, null, null, null, 0), "1000.00");
    BondDetailFacts bare =
        new BondDetailFacts(
            null,
            null,
            null,
            null,
            List.of(),
            List.of(),
            null,
            BondPageFacts.NONE,
            List.of(),
            null);
    GetScreenerBondDetail useCase =
        detailUseCase(new SettableHolder(copy(List.of(bond))), (isin, tradeDate) -> bare);

    assertThat(useCase.find(bond.isin(), 1).orElseThrow().outstandingFaceValue())
        .isEqualTo(
            new OutstandingFaceValue(new BigDecimal("1000.00"), FaceValueBasis.LAST_TRADE, null));
  }

  /**
   * G2-R2: a full redemption due before the as-of date gives 0 only for a matured row; for a row
   * that is not matured the chain goes on to the partial redemption due before it.
   */
  @Test
  void fullRedemptionDueBeforeTheAsOfDateGivesZeroOnlyForMaturedRow() {
    LocalDate partialOn = AS_OF.minusMonths(2);
    LocalDate fullOn = AS_OF.minusDays(10);
    BondDetailFacts redeemed =
        new BondDetailFacts(
            null,
            new BigDecimal("1000"),
            null,
            null,
            List.of(),
            List.of(
                flow("Partial Redemption", partialOn, "400", "600"),
                flow("Full Redemption", fullOn, "600", null)),
            null,
            BondPageFacts.NONE,
            List.of(),
            null);
    ScreenerBond live = row(isin(1), null, null, null, null, AS_OF.plusYears(1), 0);
    ScreenerBond matured = row(isin(2), null, null, null, null, AS_OF.minusDays(1), 0);
    GetScreenerBondDetail useCase =
        detailUseCase(
            new SettableHolder(copy(List.of(live, matured))), (isin, tradeDate) -> redeemed);

    assertThat(useCase.find(live.isin(), 1).orElseThrow().outstandingFaceValue())
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("600"), FaceValueBasis.PARTIAL_REDEMPTION, partialOn));
    assertThat(useCase.find(matured.isin(), 1).orElseThrow().outstandingFaceValue())
        .isEqualTo(
            new OutstandingFaceValue(BigDecimal.ZERO, FaceValueBasis.FULL_REDEMPTION, fullOn));
  }

  /** Test case U-SCR-31: the yield read is for the row's own last trade date. */
  @Test
  void readsTheYieldRecordOfTheRowsLastTradeDate() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, "101.25", AS_OF.plusYears(1), 4);
    List<LocalDate> tradeDates = new ArrayList<>();
    GetScreenerBondDetail useCase =
        detailUseCase(
            new SettableHolder(copy(List.of(bond))),
            (isin, tradeDate) -> {
              tradeDates.add(tradeDate);
              return FACTS;
            });

    useCase.find(bond.isin(), 1);

    assertThat(tradeDates).containsExactly(bond.lastTrade().tradeDate());
  }

  /** Test case U-SCR-31: a stored record is carried as stored, and is available without reason. */
  @Test
  void carriesTheStoredYieldRecordAsStored() {
    BondYield record =
        new BondYield(
            1,
            LocalDate.parse("2026-11-30"),
            new BigDecimal("101.2500"),
            new BigDecimal("-1.50"),
            new BigDecimal("99.7500"),
            new BigDecimal("100.00"),
            YieldCompounding.YEARLY,
            PriceBasis.DIRTY,
            PriceBasisSource.SOURCE,
            YieldFigure.shown(new BigDecimal("0.081234567890")),
            YieldFigure.absent(YieldReason.IRREGULAR_SCHEDULE),
            YieldFigure.shown(new BigDecimal("0.080000000000")),
            Instant.parse("2026-11-27T12:00:00Z"));

    BondYield carried = yieldOf(withRecord(record));

    assertThat(carried).isEqualTo(record);
    assertThat(carried.available()).isTrue();
    assertThat(carried.accruedInterest()).isEqualTo(new BigDecimal("-1.50"));
    assertThat(carried.streetYield().reason()).isEqualTo(YieldReason.IRREGULAR_SCHEDULE);
  }

  /** Test case U-SCR-31: without a record every figure is not yet computed, never missing. */
  @Test
  void givesNotYetComputedEverywhereWithoutRecord() {
    BondYield carried = yieldOf(FACTS);

    assertThat(carried).isEqualTo(BondYield.notYetComputed());
    assertThat(carried.available()).isFalse();
    assertThat(carried.xirr()).isEqualTo(YieldFigure.absent(YieldReason.NOT_YET_COMPUTED));
    assertThat(carried.streetYield()).isEqualTo(YieldFigure.absent(YieldReason.NOT_YET_COMPUTED));
    assertThat(carried.vwapYield()).isEqualTo(YieldFigure.absent(YieldReason.NOT_YET_COMPUTED));
    assertThat(carried.cleanPrice()).isNull();
    assertThat(carried.settlementDate()).isNull();
    assertThat(carried.computedAt()).isNull();
    assertThat(carried.calculationVersion()).isNull();
  }

  /** Test case U-SCR-31: a failed calculation and an out-of-range value are unavailable. */
  @Test
  void calculationErrorOrOutOfRangeHeadlineIsUnavailable() {
    YieldFigure error = YieldFigure.absent(YieldReason.CALCULATION_ERROR);
    BondYield failed =
        new BondYield(
            1,
            LocalDate.parse("2026-11-30"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            error,
            error,
            error,
            Instant.parse("2026-11-27T12:00:00Z"));
    BondYield outOfRange =
        new BondYield(
            1,
            LocalDate.parse("2026-11-30"),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            YieldFigure.outOfRange(new BigDecimal("0.600000000000")),
            error,
            error,
            Instant.parse("2026-11-27T12:00:00Z"));

    assertThat(yieldOf(withRecord(failed)).available()).isFalse();
    assertThat(yieldOf(withRecord(failed)).xirr().reason())
        .isEqualTo(YieldReason.CALCULATION_ERROR);
    assertThat(yieldOf(withRecord(outOfRange)).available()).isFalse();
    assertThat(yieldOf(withRecord(outOfRange)).xirr().value())
        .isEqualTo(new BigDecimal("0.600000000000"));
  }

  /** Test case U-SCR-31: a failing yield read is not hidden as a missing record. */
  @Test
  void failingReadReachesTheCaller() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);
    GetScreenerBondDetail useCase =
        detailUseCase(
            new SettableHolder(copy(List.of(bond))),
            (isin, tradeDate) -> {
              throw new QueryTimeoutException("timed out");
            });

    assertThatThrownBy(() -> useCase.find(bond.isin(), 1))
        .isInstanceOf(QueryTimeoutException.class);
  }

  /**
   * Test case U-SCR-36, task D-4b1: the bond page fields come from the details read, listed shares
   * and tax treatment from the row, so the details and the list agree; the names are the row's.
   */
  @Test
  void pageFieldsComeFromTheReadAndListedSharesAndTaxFromTheRow() {
    ScreenerBond bond =
        withPageValues(
            row(isin(1), "Acme", null, null, null, null, 0),
            TaxTreatment.TAX_FREE,
            SharesListed.LISTED,
            List.of("OLD ACME LIMITED", "OLDER ACME LIMITED"));
    Guarantor corporate =
        Guarantor.of("Parent Limited", "Corporate", "Deed", new BigDecimal("100"));
    Guarantor personal = Guarantor.of("A Person", "Personal", "Deed", new BigDecimal("25"));
    BondPageFacts page =
        new BondPageFacts(
            // The stored CIN starts with U, but the row says LISTED: the row wins.
            "U65100MH2000PLC000001",
            "NBFC",
            new BondDetail.IndustryLevels("Financial Services", "Finance", "NBFC", "Housing"),
            new BondDetail.Issue(
                "Public Issue", AS_OF.minusYears(2), AS_OF.minusYears(2).plusDays(10), null),
            "Under Section 10(15)(iv)(h)",
            "Guaranteed",
            "Full Redemption",
            "Not applicable",
            new BondPageFacts.StoredOption("16.03.2027", "16.03.2027", "NA", "Par"),
            new BondPageFacts.StoredOption("NA;NA;NA;As per Term Sheet", "NA", "NA", "Premium"));

    BondDetail detail = detailOf(bond, withPage(page, List.of(corporate, personal)));

    assertThat(detail.issuer())
        .isEqualTo(
            new BondDetail.Issuer(
                "U65100MH2000PLC000001", SharesListed.LISTED, "NBFC", page.industry()));
    assertThat(detail.issue()).isEqualTo(page.issue());
    assertThat(detail.tax()).isEqualTo(new BondDetail.Tax(true, "Under Section 10(15)(iv)(h)"));
    assertThat(detail.guarantee())
        .isEqualTo(new BondDetail.Guarantee("Guaranteed", List.of(corporate, personal)));
    assertThat(detail.redemption().type()).isEqualTo("Full Redemption");
    assertThat(detail.redemption().defaulted()).isEqualTo("Not applicable");
    assertThat(detail.redemption().callOption())
        .isEqualTo(
            new OptionTerms(
                LocalDate.parse("2027-03-16"), false, "16.03.2027", "16.03.2027", "NA", "Par"));
    assertThat(detail.redemption().putOption()).as("not on record").isNull();
    assertThat(detail.bond().formerIssuerNames())
        .containsExactly("OLD ACME LIMITED", "OLDER ACME LIMITED");
  }

  /** Task D-4b1: whether a first option date passed is judged on the copy's as-of date. */
  @Test
  void optionFirstDatePassedIsJudgedOnTheCopysAsOfDate() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, null, null, 0);
    BondPageFacts.StoredOption dayBefore =
        new BondPageFacts.StoredOption(null, AS_OF.minusDays(1).toString(), null, null);
    BondPageFacts.StoredOption onTheDay =
        new BondPageFacts.StoredOption(null, AS_OF.toString(), null, null);
    BondPageFacts page =
        new BondPageFacts(
            null,
            null,
            BondDetail.IndustryLevels.NONE,
            BondDetail.Issue.NONE,
            null,
            null,
            null,
            null,
            dayBefore,
            onTheDay);

    BondDetail.Redemption redemption = detailOf(bond, withPage(page, List.of())).redemption();

    assertThat(redemption.callOption())
        .extracting(OptionTerms::firstDate, OptionTerms::firstDatePassed)
        .containsExactly(AS_OF.minusDays(1), true);
    assertThat(redemption.putOption())
        .extracting(OptionTerms::firstDate, OptionTerms::firstDatePassed)
        .containsExactly(AS_OF, false);
  }

  /** Task D-4b1: the details' tax-free flag follows the row's tax treatment. */
  @ParameterizedTest
  @CsvSource(
      value = {"TAX_FREE, true", "TAXABLE, false", "NOT_KNOWN, null"},
      nullValues = "null")
  void taxFreeFollowsTheRowsTaxTreatment(TaxTreatment treatment, @Nullable Boolean taxFree) {
    ScreenerBond bond =
        withPageValues(
            row(isin(1), "Acme", null, null, null, null, 0),
            treatment,
            SharesListed.NOT_KNOWN,
            List.of());

    BondDetail detail = detailOf(bond, withPage(BondPageFacts.NONE, List.of()));

    assertThat(detail.tax()).isEqualTo(new BondDetail.Tax(taxFree, null));
    assertThat(detail.issuer())
        .isEqualTo(
            new BondDetail.Issuer(
                null, SharesListed.NOT_KNOWN, null, BondDetail.IndustryLevels.NONE));
    assertThat(detail.guarantee()).isEqualTo(new BondDetail.Guarantee(null, List.of()));
    assertThat(detail.redemption()).isEqualTo(new BondDetail.Redemption(null, null, null, null));
  }

  private static BondDetail detailOf(ScreenerBond bond, BondDetailFacts facts) {
    return detailUseCase(new SettableHolder(copy(List.of(bond))), (isin, tradeDate) -> facts)
        .find(bond.isin(), 1)
        .orElseThrow();
  }

  private static BondDetailFacts withPage(BondPageFacts page, List<Guarantor> guarantors) {
    return new BondDetailFacts(
        FACTS.allotmentDate(),
        FACTS.originalFaceValue(),
        FACTS.assetCoverageBasis(),
        FACTS.assetCoverage(),
        FACTS.collateralAssets(),
        FACTS.scheduledCashFlows(),
        null,
        page,
        guarantors,
        null);
  }

  private static ScreenerBond withPageValues(
      ScreenerBond bond,
      TaxTreatment taxTreatment,
      SharesListed sharesListed,
      List<String> formerIssuerNames) {
    return new ScreenerBond(
        bond.isin(),
        bond.issuerName(),
        bond.bseScripCode(),
        bond.rating(),
        bond.ratings(),
        bond.ratedBy(),
        bond.couponRate(),
        bond.incomePerLakhFaceValuePerYear(),
        bond.interestFrequency(),
        bond.structure(),
        bond.redemptionDate(),
        bond.matured(),
        bond.lastTrade(),
        bond.tradedVolumes(),
        bond.backing(),
        bond.repaymentPriority(),
        bond.issuerType(),
        bond.defaultOnRecord(),
        bond.creditEnhanced(),
        bond.yieldToMaturity(),
        "ACME 9.4 NCD 12JL28",
        "ACME9.4",
        formerIssuerNames,
        "Housing",
        taxTreatment,
        sharesListed,
        null);
  }

  private static BondDetailFacts withRecord(BondYield record) {
    return new BondDetailFacts(
        FACTS.allotmentDate(),
        FACTS.originalFaceValue(),
        FACTS.assetCoverageBasis(),
        FACTS.assetCoverage(),
        FACTS.collateralAssets(),
        FACTS.scheduledCashFlows(),
        record,
        BondPageFacts.NONE,
        List.of(),
        null);
  }

  private BondYield yieldOf(BondDetailFacts facts) {
    ScreenerBond bond = row(isin(1), "Acme", null, null, "101.25", AS_OF.plusYears(1), 4);
    GetScreenerBondDetail useCase =
        detailUseCase(new SettableHolder(copy(List.of(bond))), (isin, tradeDate) -> facts);
    return useCase.find(bond.isin(), 1).orElseThrow().yieldToMaturity();
  }

  private GetScreenerBondDetail useCase(List<ScreenerBond> rows) {
    return detailUseCase(
        new SettableHolder(copy(rows)),
        (isin, tradeDate) -> {
          reads.add(isin);
          return FACTS;
        });
  }

  private static StoredCashFlow flow(
      String eventType, LocalDate dueDate, String amount, @Nullable String newFaceValue) {
    return new StoredCashFlow(
        eventType,
        dueDate,
        null,
        new BigDecimal(amount),
        newFaceValue == null ? null : new BigDecimal(newFaceValue),
        Instant.parse("2026-01-01T00:00:00Z"));
  }

  private static ScreenerBond withThreeMonthVolume(ScreenerBond bond, long units) {
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, bond.tradedVolume(period));
    }
    volumes.put(VolumePeriod.THREE_MONTHS, BigInteger.valueOf(units));
    return with(bond, bond.lastTrade(), new TradedVolumes(volumes), bond.backing());
  }

  private static ScreenerBond withLastTrade(ScreenerBond bond, String faceValue) {
    LastTrade trade = bond.lastTrade();
    return with(
        bond,
        new LastTrade(trade.tradeDate(), trade.closePrice(), new BigDecimal(faceValue), null),
        bond.tradedVolumes(),
        bond.backing());
  }

  private static ScreenerBond withBacking(ScreenerBond bond) {
    return with(bond, bond.lastTrade(), bond.tradedVolumes(), Backing.UNSECURED);
  }

  private static ScreenerBond with(
      ScreenerBond bond, LastTrade lastTrade, TradedVolumes volumes, Backing backing) {
    return new ScreenerBond(
        bond.isin(),
        bond.issuerName(),
        bond.bseScripCode(),
        bond.rating(),
        bond.ratings(),
        bond.ratedBy(),
        bond.couponRate(),
        bond.incomePerLakhFaceValuePerYear(),
        bond.interestFrequency(),
        bond.structure(),
        bond.redemptionDate(),
        bond.matured(),
        lastTrade,
        volumes,
        backing,
        bond.repaymentPriority(),
        bond.issuerType(),
        bond.defaultOnRecord(),
        bond.creditEnhanced(),
        YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
        null,
        null,
        List.of(),
        null,
        TaxTreatment.NOT_KNOWN,
        SharesListed.NOT_KNOWN,
        null);
  }

  private static GetScreenerBondDetail detailUseCase(
      ScreenerCopyHolder holder, BondDetailSource source) {
    return new GetScreenerBondDetail(
        holder, source, NoYieldFallbacks::explain, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
  }

  /** U-SCR-70: the sentence and the row's yield come from the per-request record. */
  @Test
  void wordsNoYieldFromThePerRequestRecordOnTheRequestsDate() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, "101.25", AS_OF.plusYears(1), 4);
    List<NoYieldFacts> asked = new ArrayList<>();
    YieldFigure absent = YieldFigure.absent(YieldReason.NO_CASH_FLOWS);
    BondYield record =
        new BondYield(
            5,
            AS_OF,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            absent,
            absent,
            absent,
            Instant.EPOCH);
    BondDetailFacts facts =
        new BondDetailFacts(
            null,
            null,
            null,
            null,
            List.of(),
            List.of(),
            record,
            BondPageFacts.NONE,
            List.of(),
            null,
            new BondDetailFacts.NoYieldSecurity(true, null, null, "Yes"));
    GetScreenerBondDetail useCase =
        new GetScreenerBondDetail(
            new SettableHolder(copy(List.of(bond))),
            (isin, tradeDate) -> facts,
            read -> {
              asked.add(read);
              return "Because.";
            },
            Clock.fixed(Instant.parse("2027-01-01T20:00:00Z"), ZoneOffset.UTC));

    ScreenerBond detail = useCase.find(bond.isin(), 1).orElseThrow().bond();

    assertThat(detail.yieldToMaturity()).isEqualTo(absent);
    assertThat(detail.noYieldReason()).isEqualTo("Because.");
    assertThat(asked)
        .singleElement()
        .satisfies(
            read -> {
              assertThat(read.reason()).isEqualTo(YieldReason.NO_CASH_FLOWS);
              assertThat(read.asOfDate()).isEqualTo(LocalDate.parse("2027-01-02"));
              assertThat(read.perpetualText()).isEqualTo("Yes");
              assertThat(read.settlementDate()).isEqualTo(AS_OF);
            });
  }

  /** U-SCR-70: a shown yield has no sentence, whatever the copy's row holds. */
  @Test
  void shownYieldHasNoSentence() {
    ScreenerBond bond = row(isin(1), "Acme", null, null, "101.25", AS_OF.plusYears(1), 4);
    YieldFigure shown = YieldFigure.shown(new BigDecimal("0.090000000000"));
    BondYield record =
        new BondYield(
            5, AS_OF, null, null, null, null, null, null, null, shown, shown, shown, Instant.EPOCH);
    BondDetailFacts facts =
        new BondDetailFacts(
            null,
            null,
            null,
            null,
            List.of(),
            List.of(),
            record,
            BondPageFacts.NONE,
            List.of(),
            null);

    ScreenerBond detail =
        detailUseCase(new SettableHolder(copy(List.of(bond))), (isin, tradeDate) -> facts)
            .find(bond.isin(), 1)
            .orElseThrow()
            .bond();

    assertThat(detail.yieldToMaturity()).isEqualTo(shown);
    assertThat(detail.noYieldReason()).isNull();
  }
}
