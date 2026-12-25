package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.BondDetail;
import com.bondplatform.dataprocessing.screener.domain.BondDetailFacts;
import com.bondplatform.dataprocessing.screener.domain.BondPageFacts;
import com.bondplatform.dataprocessing.screener.domain.BondYield;
import com.bondplatform.dataprocessing.screener.domain.CashFlowScheduler;
import com.bondplatform.dataprocessing.screener.domain.CashFlowTable;
import com.bondplatform.dataprocessing.screener.domain.DataAge;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.NoYieldExplainer;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFacts;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.OutstandingFaceValue;
import com.bondplatform.dataprocessing.screener.domain.PurchaseSums;
import com.bondplatform.dataprocessing.screener.domain.RepairedCashFlows;
import com.bondplatform.dataprocessing.screener.domain.ScheduleNote;
import com.bondplatform.dataprocessing.screener.domain.ScheduleRepair;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.TradingSummary;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Answers {@code GET /v1/screener/bonds/{isin}} (LLD section 20.12, decision 0014): the bond's row
 * from the environment's copy, joined with a per-ISIN read of the details the copy does not hold.
 * Only a bond of the copy has details, so the page and the list always agree. The values of
 * decision 0016 come from the same row and read: no statement is added. The yield record of
 * decision 0020 is the fourth statement of that read, for the row's last trade date, and its
 * absence is a value, never a missing property. The bond page fields of decision 0024 come from the
 * same read; listed shares and tax treatment are the row's, so the details and the list agree, and
 * option terms are worked out on the copy's as-of date.
 */
public class GetScreenerBondDetail {

  private final ScreenerCopyHolder holder;
  private final BondDetailSource source;

  private final NoYieldExplainer explainer;
  private final Clock clock;

  /**
   * Creates the use case.
   *
   * @param holder the environment's copy
   * @param source reads one bond's facts
   * @param explainer words why the bond has no yield
   * @param clock the request's date, against which that sentence is read
   */
  public GetScreenerBondDetail(
      ScreenerCopyHolder holder, BondDetailSource source, NoYieldExplainer explainer, Clock clock) {
    this.holder = holder;
    this.source = source;
    this.explainer = explainer;
    this.clock = clock;
  }

  /**
   * Returns a bond's details for a number of bonds.
   *
   * @param isin the bond
   * @param quantity the number of bonds the cash-flow table is worked out for, 1 to 10,000
   * @return the details, or empty when the bond is not in the copy
   * @throws ScreenerCopyUnavailableException when the copy is due and its load fails
   * @throws org.springframework.dao.DataAccessException when the per-ISIN read fails
   */
  public Optional<BondDetail> find(Isin isin, int quantity) {
    ScreenerCopy copy = holder.current().copy();
    Optional<ScreenerBond> row =
        copy.rows().stream().filter(bond -> bond.isin().equals(isin)).findFirst();
    return row.map(
        bond -> detail(copy, bond, source.read(isin, bond.lastTrade().tradeDate()), quantity));
  }

  private BondDetail detail(
      ScreenerCopy copy, ScreenerBond bond, BondDetailFacts facts, int quantity) {
    BigDecimal cover = facts.assetCoverage();
    boolean unsecured = bond.backing() == Backing.UNSECURED;
    LastTrade lastTrade = bond.lastTrade();
    BondYield stored = facts.yieldRecord();
    BondYield yield = stored == null ? BondYield.notYetComputed() : stored;
    BondPageFacts page = facts.page();
    ScheduleRepair repair = facts.scheduleRepair();
    CashFlowTable table =
        RepairedCashFlows.apply(
            CashFlowScheduler.schedule(
                facts.scheduledCashFlows(), facts.originalFaceValue(), copy.asOfDate(), quantity),
            repair,
            copy.asOfDate());
    return new BondDetail(
        copy.anchorDate(),
        copy.asOfDate(),
        // From the same read as the table and the yield, not from the copy (LLD sections 28.4,
        // 29.4)
        bond.withScheduleNote(repair == null ? null : ScheduleNote.of(repair, copy.asOfDate()))
            .withYield(yield.xirr(), noYieldReason(bond, facts, yield)),
        facts.allotmentDate(),
        cover == null ? null : new BondDetail.SecurityCover(cover, facts.assetCoverageBasis()),
        unsecured ? List.of() : facts.collateralAssets(),
        TradingSummary.of(bond, copy.rows()),
        table,
        DataAge.of(lastTrade.tradeDate(), copy.asOfDate()),
        bond.tradedVolume(VolumePeriod.THREE_MONTHS).signum() == 0,
        OutstandingFaceValue.resolve(
            table.faceValueAtAsOf(),
            bond.matured(),
            facts.originalFaceValue(),
            lastTrade.faceValue()),
        PurchaseSums.of(bond.closePrice(), table),
        yield,
        new BondDetail.Issuer(
            page.issuerCin(), bond.sharesListed(), page.issuerNature(), page.industry()),
        page.issue(),
        BondDetail.Tax.of(bond.taxTreatment(), page.incomeTaxSection()),
        new BondDetail.Guarantee(page.guaranteeStatus(), facts.guarantors()),
        new BondDetail.Redemption(
            page.redemptionType(),
            page.defaultedRedemption(),
            page.callOption().terms(copy.asOfDate()),
            page.putOption().terms(copy.asOfDate())));
  }

  /** The sentence from the per-request record, or {@code null} when it shows a yield. */
  private @Nullable String noYieldReason(
      ScreenerBond bond, BondDetailFacts facts, BondYield yield) {
    YieldReason reason = yield.xirr().reason();
    if (reason == null) {
      return null;
    }
    BondDetailFacts.NoYieldSecurity security = facts.noYield();
    if (security == null) {
      return NoYieldFallbacks.of(reason);
    }
    return explainer.explain(
        new NoYieldFacts(
            bond.isin(),
            reason,
            facts.scheduledCashFlows(),
            security.nsdlRecordStored() || !facts.scheduledCashFlows().isEmpty(),
            facts.scheduledCashFlows().stream().anyMatch(flow -> flow.dueDate() != null),
            facts.allotmentDate(),
            security.redemptionDate(),
            security.couponRatePercent(),
            security.perpetualText(),
            bond.lastTrade().tradeDate(),
            bond.lastTrade().faceValue(),
            yield.settlementDate(),
            yield.cleanPrice(),
            yield.dirtyPrice(),
            yield.priceBasis(),
            yield.priceBasisSource(),
            facts.scheduleRepair(),
            ScreenerCopy.asOfDateAt(clock.instant())));
  }
}
