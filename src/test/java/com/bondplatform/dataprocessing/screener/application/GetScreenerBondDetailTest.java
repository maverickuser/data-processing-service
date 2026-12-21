package com.bondplatform.dataprocessing.screener.application;

import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.ANCHOR;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.AS_OF;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.copy;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.isin;
import static com.bondplatform.dataprocessing.screener.application.ScreenerRows.row;
import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.application.ScreenerRows.SettableHolder;
import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.FaceValueBasis;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
import com.bondplatform.dataprocessing.screener.domain.PurchaseSums;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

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
                  Instant.parse("2026-01-01T00:00:00Z"))));

  private final List<Isin> reads = new ArrayList<>();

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
        new BondDetailFacts(null, null, "basis", null, FACTS.collateralAssets(), List.of());
    SettableHolder holder = new SettableHolder(copy(List.of(unsecured)));
    GetScreenerBondDetail useCase = new GetScreenerBondDetail(holder, isin -> withoutCover);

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
    BondDetailFacts bare = new BondDetailFacts(null, null, null, null, List.of(), List.of());
    GetScreenerBondDetail useCase =
        new GetScreenerBondDetail(new SettableHolder(copy(List.of(bond))), isin -> bare);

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
                flow("Full Redemption", fullOn, "600", null)));
    ScreenerBond live = row(isin(1), null, null, null, null, AS_OF.plusYears(1), 0);
    ScreenerBond matured = row(isin(2), null, null, null, null, AS_OF.minusDays(1), 0);
    GetScreenerBondDetail useCase =
        new GetScreenerBondDetail(
            new SettableHolder(copy(List.of(live, matured))), isin -> redeemed);

    assertThat(useCase.find(live.isin(), 1).orElseThrow().outstandingFaceValue())
        .isEqualTo(
            new OutstandingFaceValue(
                new BigDecimal("600"), FaceValueBasis.PARTIAL_REDEMPTION, partialOn));
    assertThat(useCase.find(matured.isin(), 1).orElseThrow().outstandingFaceValue())
        .isEqualTo(
            new OutstandingFaceValue(BigDecimal.ZERO, FaceValueBasis.FULL_REDEMPTION, fullOn));
  }

  private GetScreenerBondDetail useCase(List<ScreenerBond> rows) {
    return new GetScreenerBondDetail(
        new SettableHolder(copy(rows)),
        isin -> {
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
        bond.creditEnhanced());
  }
}
