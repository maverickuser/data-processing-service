package com.bondplatform.dataprocessing.screener.adapter.web;

import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerBondPageResponse.Bond;
import com.bondplatform.dataprocessing.screener.adapter.web.ScreenerBondPageResponse.Percent;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
import com.bondplatform.dataprocessing.screener.domain.PaymentAmounts;
import com.bondplatform.dataprocessing.screener.domain.PaymentKind;
import com.bondplatform.dataprocessing.screener.domain.PaymentRepair;
import com.bondplatform.dataprocessing.screener.domain.PurchaseSums;
import com.bondplatform.dataprocessing.screener.domain.TradingSummary;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The body of {@code GET /v1/screener/bonds/{isin}} (LLD section 20.12, decision 0014): every
 * property present, a value without a source {@code null}. Every amount, sum and product is worked
 * out here, so the site only renders. Its only yields are {@code bond.ytm} and {@code
 * yieldToMaturity} (decision 0020); it never holds an outstanding principal, a field source, a
 * storage location or a source URL. The values of decision 0016 follow {@code bond}; the
 * outstanding face value is written as the domain holds it, its rule named {@code basis}. The bond
 * page fields of decision 0024 follow the yield, written as the domain holds them: a guarantor
 * other than a company or a government has no name, nature or details to write.
 */
record ScreenerBondDetailResponse(
    @Nullable LocalDate latestTradeDate,
    LocalDate asOfDate,
    String volumePeriod,
    Bond bond,
    @Nullable Long lastTradeAgeDays,
    @Nullable Boolean priceStale,
    boolean thinlyTraded,
    @Nullable OutstandingFaceValue outstandingFaceValue,
    @Nullable LocalDate issueDate,
    @Nullable SecurityCover securityCover,
    List<CollateralAsset> collateralAssets,
    Trading trading,
    CashFlows cashFlows,
    BondYieldResponse yieldToMaturity,
    Names names,
    BondDetail.Issuer issuer,
    BondDetail.Issue issue,
    BondDetail.Tax tax,
    BondDetail.Guarantee guarantee,
    BondDetail.Redemption redemption) {

  /** The volume period of {@code bond.tradedVolume}: one month, as the list's default. */
  static final VolumePeriod BOND_VOLUME_PERIOD = VolumePeriod.ONE_MONTH;

  /** Maps a bond's details. */
  static ScreenerBondDetailResponse of(BondDetail detail) {
    BondDetail.SecurityCover cover = detail.securityCover();
    TradingSummary trading = detail.trading();
    CashFlowTable table = detail.cashFlows();
    DataAge age = detail.lastTradeAge();
    PurchaseSums purchase = detail.purchase();
    return new ScreenerBondDetailResponse(
        detail.latestTradeDate(),
        detail.asOfDate(),
        BOND_VOLUME_PERIOD.wireName(),
        Bond.of(detail.bond(), BOND_VOLUME_PERIOD, detail.asOfDate()),
        age == null ? null : age.days(),
        age == null ? null : age.stale(),
        detail.thinlyTraded(),
        detail.outstandingFaceValue(),
        detail.issueDate(),
        cover == null ? null : new SecurityCover(Percent.of(cover.value()), cover.basis()),
        detail.collateralAssets().stream()
            .map(
                asset ->
                    new CollateralAsset(asset.assetType(), asset.description(), asset.remarks()))
            .toList(),
        new Trading(
            trading.issuerBondCount(),
            trading.periods().stream()
                .map(
                    period ->
                        new PeriodVolume(
                            period.period().wireName(), period.bond(), period.issuer()))
                .toList()),
        new CashFlows(
            table.quantity(),
            table.payments().stream()
                .map(
                    payment ->
                        new Payment(
                            payment.dueDate(),
                            payment.kind(),
                            Amounts.of(payment.perBond()),
                            Amounts.of(payment.forQuantity()),
                            payment.repair()))
                .toList(),
            Amounts.of(table.totalPerBond()),
            Amounts.of(table.totalForQuantity()),
            purchase.youPay(),
            purchase.youReceive(),
            purchase.youEarn(),
            purchase.youGetBack()),
        BondYieldResponse.of(
            detail.yieldToMaturity(),
            detail.bond().lastTrade().tradeDate(),
            age == null ? null : age.days()),
        new Names(
            detail.bond().bondName(),
            detail.bond().bseShortName(),
            detail.bond().formerIssuerNames()),
        detail.issuer(),
        detail.issue(),
        detail.tax(),
        detail.guarantee(),
        detail.redemption());
  }

  /** The bond's names (decision 0024): its own, the BSE short name and the issuer's former ones. */
  record Names(
      @Nullable String bondName, @Nullable String bseShortName, List<String> formerIssuerNames) {}

  /** The asset cover: a percentage and what it is measured on. */
  record SecurityCover(@Nullable Percent value, @Nullable String basis) {}

  /** A recorded collateral asset, as stored. */
  record CollateralAsset(
      @Nullable String assetType, @Nullable String description, @Nullable String remarks) {}

  /** The trading table: the issuer's bond count and one entry per period. */
  record Trading(@Nullable Integer issuerBondCount, List<PeriodVolume> periods) {}

  /** One period's bonds traded, for this bond and for all of its issuer's bonds. */
  record PeriodVolume(String period, BigInteger bond, @Nullable BigInteger issuer) {}

  /**
   * The future payments for {@code quantity} bonds, with their totals and what buying them costs
   * and pays back (decision 0016).
   */
  record CashFlows(
      int quantity,
      List<Payment> payments,
      Amounts totalPerBond,
      Amounts totalForQuantity,
      @Nullable BigDecimal youPay,
      @Nullable BigDecimal youReceive,
      @Nullable BigDecimal youEarn,
      PurchaseSums.@Nullable GetBack youGetBack) {}

  /** One future payment, on one bond and on the requested number of bonds. */
  record Payment(
      LocalDate dueDate,
      PaymentKind kind,
      Amounts perBond,
      Amounts forQuantity,
      @Nullable PaymentRepair repair) {}

  /** Rupee amounts; a part that is not known is {@code null}. */
  record Amounts(
      @Nullable BigDecimal interest, @Nullable BigDecimal principal, @Nullable BigDecimal total) {

    static Amounts of(PaymentAmounts amounts) {
      return new Amounts(amounts.interest(), amounts.principal(), amounts.total());
    }
  }
}
