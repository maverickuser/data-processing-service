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
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Test case U-SCR-19, decision 0014: the bond details use case joins the copy's row with the
 * per-ISIN read (LLD section 20.12).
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
  }

  private GetScreenerBondDetail useCase(List<ScreenerBond> rows) {
    return new GetScreenerBondDetail(
        new SettableHolder(copy(rows)),
        isin -> {
          reads.add(isin);
          return FACTS;
        });
  }

  private static ScreenerBond withBacking(ScreenerBond bond) {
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
        Backing.UNSECURED,
        bond.repaymentPriority(),
        bond.issuerType(),
        bond.defaultOnRecord(),
        bond.creditEnhanced());
  }
}
