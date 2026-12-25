package com.bondplatform.dataprocessing.screener.application;

import com.bondplatform.dataprocessing.screener.domain.Backing;
import com.bondplatform.dataprocessing.screener.domain.InterestFrequency;
import com.bondplatform.dataprocessing.screener.domain.IssuerType;
import com.bondplatform.dataprocessing.screener.domain.LastTrade;
import com.bondplatform.dataprocessing.screener.domain.Maturity;
import com.bondplatform.dataprocessing.screener.domain.NoYieldFallbacks;
import com.bondplatform.dataprocessing.screener.domain.RatingAgencyGroup;
import com.bondplatform.dataprocessing.screener.domain.RepaymentPriority;
import com.bondplatform.dataprocessing.screener.domain.ScreenerBond;
import com.bondplatform.dataprocessing.screener.domain.ScreenerCopy;
import com.bondplatform.dataprocessing.screener.domain.ScreenerLoad;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRating;
import com.bondplatform.dataprocessing.screener.domain.ScreenerRowBuilder;
import com.bondplatform.dataprocessing.screener.domain.SharesListed;
import com.bondplatform.dataprocessing.screener.domain.Structure;
import com.bondplatform.dataprocessing.screener.domain.TaxTreatment;
import com.bondplatform.dataprocessing.screener.domain.TradedVolumes;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.application.RecordedMetrics;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/** Screener rows and a holder serving a chosen copy, for the use-case tests. */
final class ScreenerRows {

  static final LocalDate AS_OF = LocalDate.parse("2026-11-30");
  static final LocalDate ANCHOR = LocalDate.parse("2026-11-27");

  private ScreenerRows() {}

  /** Builds a row; {@code rating} is a rating text of agency CRISIL, or {@code null}. */
  static ScreenerBond row(
      String isin,
      @Nullable String issuerName,
      @Nullable String rating,
      @Nullable String coupon,
      @Nullable String price,
      @Nullable LocalDate redemptionDate,
      long volume) {
    List<ScreenerRating> ratings =
        rating == null ? List.of() : List.of(ScreenerRating.of("CRISIL", rating, null, null));
    ScreenerRating lead =
        ratings.stream().filter(entry -> entry.notch() != null).findFirst().orElse(null);
    Set<RatingAgencyGroup> ratedBy = EnumSet.noneOf(RatingAgencyGroup.class);
    if (lead != null) {
      ratedBy.add(lead.agency());
    }
    Map<VolumePeriod, BigInteger> volumes = new EnumMap<>(VolumePeriod.class);
    for (VolumePeriod period : VolumePeriod.values()) {
      volumes.put(period, BigInteger.valueOf(volume));
    }
    return new ScreenerBond(
        Isin.of(isin),
        issuerName,
        null,
        lead,
        ratings,
        ratedBy,
        coupon == null ? null : new BigDecimal(coupon),
        null,
        InterestFrequency.OTHER,
        Structure.NOT_KNOWN,
        redemptionDate,
        Maturity.isMatured(redemptionDate, AS_OF),
        new LastTrade(ANCHOR, price == null ? null : new BigDecimal(price), null, null),
        new TradedVolumes(volumes),
        Backing.NOT_KNOWN,
        RepaymentPriority.NOT_KNOWN,
        IssuerType.NOT_KNOWN,
        false,
        false,
        YieldFigure.absent(YieldReason.NOT_YET_COMPUTED),
        null,
        null,
        List.of(),
        null,
        TaxTreatment.NOT_KNOWN,
        SharesListed.NOT_KNOWN,
        null);
  }

  /** Returns the row with this yield reason and no yield value. */
  static ScreenerBond withReason(ScreenerBond bond, YieldReason reason) {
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
        YieldFigure.absent(reason),
        bond.bondName(),
        bond.bseShortName(),
        bond.formerIssuerNames(),
        bond.industry(),
        bond.taxTreatment(),
        bond.sharesListed(),
        null);
  }

  /**
   * Rows with many ties and unknown values, so pages start inside them; ISINs from {@code from}.
   */
  static List<ScreenerBond> mixedRows(int from, int count, long seed) {
    Random random = new Random(seed);
    String[] ratings = {"CRISIL AAA", "CRISIL AA-", "CARE BB", "CARE D", "WITHDRAWN"};
    List<ScreenerBond> rows = new ArrayList<>();
    for (int i = from; i < from + count; i++) {
      rows.add(
          row(
              isin(i),
              random.nextInt(10) == 0 ? null : "ISSUER " + random.nextInt(150),
              random.nextInt(4) == 0 ? null : ratings[random.nextInt(ratings.length)],
              random.nextInt(3) == 0 ? null : Integer.toString(random.nextInt(4) + 6),
              random.nextInt(3) == 0 ? null : Integer.toString(random.nextInt(5) + 98),
              random.nextInt(3) == 0 ? null : AS_OF.plusMonths(random.nextInt(6)),
              random.nextInt(3)));
    }
    Collections.shuffle(rows, random);
    return rows;
  }

  static String isin(int number) {
    return String.format("INE%09d", number);
  }

  static ScreenerCopy copy(List<ScreenerBond> rows) {
    return new ScreenerCopy(rows, ANCHOR, AS_OF, Instant.parse("2026-11-30T03:00:00Z"));
  }

  /** A holder that serves whichever copy the test sets, and counts its calls. */
  static final class SettableHolder extends ScreenerCopyHolder {

    final AtomicInteger calls = new AtomicInteger();
    private ScreenerCopy served;
    private @Nullable RuntimeException failure;

    SettableHolder(ScreenerCopy served) {
      super(
          new ScreenerCopyLoader(
              asOfDate -> ScreenerLoad.NO_ANCHOR,
              new ScreenerRowBuilder(NoYieldFallbacks::explain),
              Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)),
          () -> 0L,
          Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
          new RecordedMetrics());
      this.served = served;
    }

    void serve(ScreenerCopy copy) {
      served = copy;
    }

    void fail(RuntimeException exception) {
      failure = exception;
    }

    @Override
    public synchronized HeldScreenerCopy current() {
      calls.incrementAndGet();
      if (failure != null) {
        throw failure;
      }
      return new HeldScreenerCopy(served, false);
    }
  }
}
