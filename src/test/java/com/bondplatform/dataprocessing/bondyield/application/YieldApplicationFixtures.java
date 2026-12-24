package com.bondplatform.dataprocessing.bondyield.application;

import com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldCalculator;
import com.bondplatform.dataprocessing.bondyield.domain.BondYieldRecord;
import com.bondplatform.dataprocessing.bondyield.domain.DecimalMath;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecider;
import com.bondplatform.dataprocessing.bondyield.domain.PriceBasisDecision;
import com.bondplatform.dataprocessing.bondyield.domain.YieldInputs;
import com.bondplatform.dataprocessing.bondyield.domain.YieldPrices;
import com.bondplatform.dataprocessing.bondyield.domain.YieldSolver;
import com.bondplatform.dataprocessing.publication.domain.DailyMarketSummary;
import com.bondplatform.dataprocessing.publication.domain.SourceReference;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.shared.domain.ExchangeName;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import com.bondplatform.dataprocessing.shared.domain.JobId;
import com.bondplatform.dataprocessing.shared.domain.TradeDate;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Builders and in-memory ports the yield application tests share. */
final class YieldApplicationFixtures {

  /** A review on the real decider and calculator, against the given in-memory ports. */
  static ReviewPriceBases review(FakeInputs inputs, FakeBases bases, BondYieldStore store) {
    BondYieldCalculator calculator = new BondYieldCalculator(new DecimalMath(), new YieldSolver());
    return new ReviewPriceBases(
        inputs,
        bases,
        store,
        new ContainedCalculation(calculator),
        new PriceBasisDecider(calculator));
  }

  /** One evidence day of a close of 100 per 100 of face value, with three trades. */
  static BasisEvidenceDay evidenceDay(String date, @Nullable String reported) {
    return new BasisEvidenceDay(
        LocalDate.parse(date),
        new BigDecimal("100.00"),
        new BigDecimal("100"),
        BigInteger.valueOf(1000),
        BigInteger.valueOf(3),
        reported == null ? null : new BigDecimal(reported));
  }

  static final Instant NOW = Instant.parse("2026-10-05T10:00:00Z");

  private YieldApplicationFixtures() {}

  /** A half-yearly 10% bond: allotted 15 Jul 2026, three coupons of 5, redeemed 15 Jan 2028. */
  static YieldInputs bond() {
    Instant recorded = Instant.parse("2026-01-01T00:00:00Z");
    return new YieldInputs(
        List.of(
            flow("Interest", "2027-01-15", "5.00", recorded),
            flow("Interest", "2027-07-15", "5.00", recorded),
            flow("Interest", "2028-01-15", "5.00", recorded),
            flow("Full Redemption", "2028-01-15", "100.00", recorded)),
        LocalDate.parse("2026-07-15"),
        LocalDate.parse("2028-01-15"));
  }

  /**
   * The same bond with its principal in two partial redemptions of 50, the last one the final
   * redemption that calculation version 3 promotes on a face value of 100 (decision 0031).
   */
  static YieldInputs partialOnlyBond() {
    Instant recorded = Instant.parse("2026-01-01T00:00:00Z");
    return new YieldInputs(
        List.of(
            flow("Interest", "2027-01-15", "5.00", recorded),
            flow("Partial Redemption", "2027-01-15", "50.00", recorded),
            flow("Interest", "2028-01-15", "2.50", recorded),
            flow("Partial Redemption", "2028-01-15", "50.00", recorded)),
        LocalDate.parse("2026-07-15"),
        LocalDate.parse("2028-01-15"));
  }

  /** A bond whose final "Full Redemption" holds only its last coupon: a low redemption total. */
  static YieldInputs lowTotalBond() {
    Instant recorded = Instant.parse("2026-01-01T00:00:00Z");
    return new YieldInputs(
        List.of(
            flow("Interest", "2027-01-15", "5.00", recorded),
            flow("Full Redemption", "2027-01-15", "5.00", recorded)),
        LocalDate.parse("2026-07-15"),
        LocalDate.parse("2027-01-15"));
  }

  private static StoredCashFlow flow(String type, String due, String amount, Instant recorded) {
    return new StoredCashFlow(
        type, LocalDate.parse(due), null, new BigDecimal(amount), null, recorded);
  }

  static YieldPrices prices(String isin, String tradeDate, @Nullable String close) {
    return new YieldPrices(
        Isin.of(isin),
        LocalDate.parse(tradeDate),
        "BSE",
        close == null ? null : new BigDecimal(close),
        new BigDecimal("100.00"),
        new BigInteger("1000"),
        new BigDecimal("100000.00"));
  }

  static DailyMarketSummary summary(String isin, String tradeDate, String exchange, String close) {
    return new DailyMarketSummary(
        Isin.of(isin),
        TradeDate.parseIso(tradeDate),
        ExchangeName.of(exchange),
        null,
        null,
        null,
        null,
        new BigDecimal(close),
        new BigInteger("1000"),
        null,
        new BigDecimal("100000.00"),
        new BigDecimal("100.00"),
        null,
        new SourceReference(
            new JobId(UUID.fromString("0190f3a0-0000-7000-8000-000000000001")),
            "BSE_fgroup01012026.csv",
            "2"));
  }

  /** An in-memory input port that records what it was asked. */
  static final class FakeInputs implements BondYieldInputs {
    final Map<Isin, YieldInputs> inputs = new java.util.HashMap<>();
    final List<YieldPrices> summaries = new ArrayList<>();
    @Nullable LocalDate anchor;
    @Nullable LocalDate lastFrom;
    final List<Collection<Isin>> inputReads = new ArrayList<>();
    @Nullable RuntimeException failure;
    final Map<Isin, List<com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay>>
        evidence = new java.util.HashMap<>();

    @Override
    public Map<Isin, YieldInputs> inputsFor(Collection<Isin> isins) {
      if (failure != null) {
        throw failure;
      }
      inputReads.add(List.copyOf(isins));
      Map<Isin, YieldInputs> requested = new java.util.HashMap<>(inputs);
      requested.keySet().retainAll(isins);
      return requested;
    }

    @Override
    public Map<Isin, List<com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay>>
        evidenceFor(Collection<Isin> isins) {
      if (failure != null) {
        throw failure;
      }
      Map<Isin, List<com.bondplatform.dataprocessing.bondyield.domain.BasisEvidenceDay>> requested =
          new java.util.HashMap<>();
      isins.forEach(isin -> requested.put(isin, evidence.getOrDefault(isin, List.of())));
      return requested;
    }

    @Override
    public List<YieldPrices> bseSummaries(Isin isin, @Nullable LocalDate fromExclusive) {
      lastFrom = fromExclusive;
      return summaries.stream()
          .filter(p -> p.isin().equals(isin))
          .filter(p -> fromExclusive == null || p.tradeDate().isAfter(fromExclusive))
          .toList();
    }

    @Override
    public List<Isin> isinsWithBseSummaries(@Nullable Isin afterIsin, int limit) {
      return summaries.stream()
          .map(YieldPrices::isin)
          .distinct()
          .filter(isin -> afterIsin == null || isin.value().compareTo(afterIsin.value()) > 0)
          .sorted(java.util.Comparator.comparing(Isin::value))
          .limit(limit)
          .toList();
    }

    @Override
    public Optional<LocalDate> anchorDate() {
      return Optional.ofNullable(anchor);
    }
  }

  /** An in-memory store that keeps the last write per key. */
  static final class FakeStore implements BondYieldStore {
    final List<BondYieldRecord> written = new ArrayList<>();
    final List<Instant> times = new ArrayList<>();
    @Nullable RuntimeException failure;

    @Override
    public void upsert(Collection<BondYieldRecord> records, Instant computedAt) {
      if (failure != null) {
        throw failure;
      }
      calls.add("upsert");
      written.addAll(records);
      times.add(computedAt);
    }

    final List<String> calls = new ArrayList<>();
    @Nullable Duration lockWait;

    @Override
    public boolean lockSecurity(Isin isin) {
      calls.add("lock " + isin.value());
      return true;
    }

    @Override
    public void limitLockWait(Duration timeout) {
      calls.add("limit");
      lockWait = timeout;
    }
  }

  /** An in-memory decision store that records what it was asked. */
  static final class FakeBases implements BondPriceBases {
    final Map<Isin, PriceBasisDecision> stored = new HashMap<>();
    final List<Collection<Isin>> reads = new ArrayList<>();
    final List<Map<Isin, PriceBasisDecision>> upserts = new ArrayList<>();
    final List<Instant> times = new ArrayList<>();
    final List<String> relabels = new ArrayList<>();
    @Nullable RuntimeException failure;

    @Override
    public Map<Isin, PriceBasisDecision> decisionsFor(Collection<Isin> isins) {
      if (failure != null) {
        throw failure;
      }
      reads.add(List.copyOf(isins));
      Map<Isin, PriceBasisDecision> found = new HashMap<>(stored);
      found.keySet().retainAll(isins);
      return found;
    }

    @Override
    public void upsert(Map<Isin, PriceBasisDecision> decisions, Instant decidedAt) {
      stored.putAll(decisions);
      upserts.add(Map.copyOf(decisions));
      times.add(decidedAt);
    }

    @Override
    public int relabel(Isin isin, PriceBasisDecision decision, Instant computedAt) {
      relabels.add(
          isin.value() + " " + decision.basis() + " " + decision.source() + " " + computedAt);
      return 1;
    }
  }
}
