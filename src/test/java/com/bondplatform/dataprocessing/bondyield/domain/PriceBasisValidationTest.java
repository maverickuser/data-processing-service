package com.bondplatform.dataprocessing.bondyield.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bondplatform.dataprocessing.screener.domain.PriceBasis;
import com.bondplatform.dataprocessing.screener.domain.PriceBasisSource;
import com.bondplatform.dataprocessing.screener.domain.StoredCashFlow;
import com.bondplatform.dataprocessing.screener.domain.VolumePeriod;
import com.bondplatform.dataprocessing.screener.domain.YieldFigure;
import com.bondplatform.dataprocessing.screener.domain.YieldReason;
import com.bondplatform.dataprocessing.shared.domain.Isin;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * U-YLD-26, the validation against BSE's yields of LLD section 26.10 (AC-8): reads {@code
 * fixtures/yield/price-basis/inputs.csv} (the stored {@code fgroup} days with that day's backfilled
 * {@code icdm} price and yield, and each bond's NSDL schedule), decides every bond with the real
 * {@link PriceBasisDecider}, computes the version 2 XIRR with the real {@link BondYieldCalculator}
 * and writes {@code target/price-basis-validation.md} with items 1 to 8. It asserts the owner's
 * target on population (c) (relaxed at R-VALIDATE, 2026-12-24: median at most 20 bp, at least 60%
 * within 25 bp) and that the decider's range step decides exactly the bonds item 7 computes. Tagged
 * {@code validation}: only {@code make test-validation} runs it, never {@code make test-unit} or
 * CI.
 */
@Tag("validation")
class PriceBasisValidationTest {

  private static final MathContext CONTEXT = new MathContext(20, RoundingMode.HALF_EVEN);
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final BigDecimal BASIS_POINTS = BigDecimal.valueOf(10_000);
  private static final BigDecimal NEAR = new BigDecimal("0.25");
  private static final BigDecimal TARGET_MEDIAN_BP = BigDecimal.valueOf(20);
  private static final BigDecimal WITHIN_BP = new BigDecimal("25");
  private static final BigDecimal TARGET_SHARE = new BigDecimal("0.60");
  private static final String AC5_BOND = "INE027E07AL1";
  private static final Path REPORT = Path.of("target", "price-basis-validation.md");

  private final PriceBasisDecider decider =
      new PriceBasisDecider(new BondYieldCalculator(new DecimalMath(), new YieldSolver()));
  private final BondYieldCalculator calculator =
      new BondYieldCalculator(new DecimalMath(), new YieldSolver());

  /** One bond of the inputs: its schedule and its fgroup days with the icdm figures. */
  private record Bond(String isin, YieldInputs inputs, List<Day> days) {}

  /** One fgroup day and that day's icdm figures, {@code null} without an icdm row. */
  private record Day(
      BasisEvidenceDay evidence,
      @Nullable BigDecimal turnover,
      @Nullable BigDecimal reportedYieldPercent) {}

  /** One day's figures: per ₹100 prices, the vote, and the version 2 and 1 yield gaps. */
  private record Assessed(
      Day day,
      boolean builds,
      @Nullable BigDecimal close,
      @Nullable BigDecimal accrued,
      @Nullable BigDecimal ratio,
      Optional<PriceBasis> vote,
      @Nullable BigDecimal gapV2,
      @Nullable BigDecimal gapV1) {}

  /** One bond's decision, holdout, step and days. */
  private record Result(
      Bond bond,
      PriceBasisDecision decision,
      @Nullable PriceBasisDecision holdout,
      int step,
      List<Assessed> days) {}

  @Test
  void reportsTheValidationAndMeetsTheOwnersTargetOnPopulationC() throws IOException {
    List<Result> results = new ArrayList<>();
    for (Bond bond : bonds().values()) {
      results.add(assess(bond));
    }
    for (Result result : results) {
      if (result.step() >= 3) {
        assertThat(votes(result, PriceBasis.CLEAN))
            .as("clean votes of " + result.bond().isin())
            .isEqualTo(result.decision().sourceCleanDays());
        assertThat(votes(result, PriceBasis.DIRTY))
            .as("dirty votes of " + result.bond().isin())
            .isEqualTo(result.decision().sourceDirtyDays());
      }
    }
    StringBuilder report = new StringBuilder();
    Figures target = report(results, report);
    Files.createDirectories(REPORT.getParent());
    Files.writeString(REPORT, report.toString(), StandardCharsets.UTF_8);

    assertThat(target.n()).as("population (c) size").isPositive();
    assertThat(target.median())
        .as("population (c) median bp")
        .isLessThanOrEqualTo(TARGET_MEDIAN_BP);
    assertThat(target.share())
        .as("population (c) within 25 bp")
        .isGreaterThanOrEqualTo(TARGET_SHARE);
  }

  /** Decides one bond, again without reported prices when they decide it, and assesses its days. */
  private Result assess(Bond bond) {
    List<BasisEvidenceDay> evidence = bond.days().stream().map(Day::evidence).toList();
    PriceBasisDecision decision = decider.decide(bond.inputs(), evidence);
    PriceBasisDecision holdout = null;
    if (decision.source() == PriceBasisSource.SOURCE) {
      holdout = decider.decide(bond.inputs(), evidence.stream().map(day -> withheld(day)).toList());
    }
    AccrualTimeline timeline = AccrualTimeline.of(bond.inputs());
    LocalDate latest = evidence.getLast().tradeDate();
    LocalDate windowStart = VolumePeriod.TWELVE_MONTHS.windowStartExclusive(latest);
    List<Assessed> days = new ArrayList<>();
    for (Day day : bond.days()) {
      if (day.evidence().tradeDate().isAfter(windowStart)) {
        days.add(assessDay(bond, timeline, day, decision));
      }
    }
    return new Result(bond, decision, holdout, stepOf(timeline, decision, days), days);
  }

  private Assessed assessDay(
      Bond bond, AccrualTimeline timeline, Day day, PriceBasisDecision decision) {
    BasisEvidenceDay evidence = day.evidence();
    LocalDate settlement = SettlementDate.of(evidence.tradeDate());
    boolean builds =
        timeline.hasCouponDate() && timeline.buildsAt(settlement, evidence.faceValue());
    Optional<BigDecimal> accrued =
        builds ? timeline.accruedAt(settlement, evidence.faceValue()) : Optional.empty();
    BigDecimal close = null;
    BigDecimal perHundred = null;
    BigDecimal ratio = null;
    Optional<PriceBasis> vote = Optional.empty();
    builds = builds && accrued.isPresent();
    if (builds) {
      PriceBasisDecider.Point point =
          PriceBasisDecider.Point.of(
              evidence,
              settlement,
              timeline.periodOf(settlement, evidence.faceValue()).orElse(null),
              accrued.get());
      close = point.close();
      perHundred = point.accrued();
      vote = point.vote();
      BigDecimal reported = evidence.weightedAveragePrice();
      if (close != null
          && perHundred != null
          && reported != null
          && close.signum() > 0
          && reported.signum() > 0
          && perHundred.compareTo(PriceBasisDecider.MINIMUM_ACCRUED) >= 0) {
        ratio = close.subtract(reported).divide(perHundred, CONTEXT);
      }
    } else if (evidence.closePrice() != null && positive(evidence.faceValue())) {
      close =
          evidence
              .closePrice()
              .multiply(HUNDRED)
              .divide(Objects.requireNonNull(evidence.faceValue()), CONTEXT);
    }
    BigDecimal gapV2 = gap(day, record(bond, day, decision).xirr());
    BigDecimal gapV1 = gap(day, record(bond, day, PriceBasisDecision.cleanDefault()).xirr());
    return new Assessed(day, builds, close, perHundred, ratio, vote, gapV2, gapV1);
  }

  private BondYieldRecord record(Bond bond, Day day, PriceBasisDecision decision) {
    BasisEvidenceDay evidence = day.evidence();
    return calculator.calculate(
        new YieldPrices(
            Isin.of(bond.isin()),
            evidence.tradeDate(),
            "BSE",
            evidence.closePrice(),
            evidence.faceValue(),
            evidence.tradedVolume(),
            day.turnover()),
        bond.inputs(),
        decision);
  }

  /** The shown XIRR less BSE's weighted average yield, in bp; {@code null} without either. */
  private static @Nullable BigDecimal gap(Day day, YieldFigure xirr) {
    BigDecimal reported = day.reportedYieldPercent();
    if (reported == null || xirr.value() == null || xirr.reason() != null) {
      return null;
    }
    return xirr.value()
        .subtract(reported.divide(HUNDRED, CONTEXT))
        .multiply(BASIS_POINTS)
        .abs(CONTEXT);
  }

  /** The step of LLD 26.4 that gave the decision. */
  private static int stepOf(
      AccrualTimeline timeline, PriceBasisDecision decision, List<Assessed> days) {
    if (!timeline.hasCouponDate() || days.stream().noneMatch(Assessed::builds)) {
      return 1;
    }
    if (decision.basis() == PriceBasis.ACCRETED) {
      return 2;
    }
    return switch (decision.source()) {
      case SOURCE -> 3;
      case INFERRED -> byFit(decision) ? 4 : 5;
      case DEFAULT -> 6;
    };
  }

  /** Whether the price-path fit (step 4) gave the decision, from its rounded evidence. */
  private static boolean byFit(PriceBasisDecision decision) {
    BigDecimal slope = decision.inferredSlope();
    BigDecimal error = decision.inferredSlopeError();
    return slope != null
        && error != null
        && PriceBasisDecider.basisOf(slope, error).equals(Optional.of(decision.basis()));
  }

  private static BasisEvidenceDay withheld(BasisEvidenceDay day) {
    return new BasisEvidenceDay(
        day.tradeDate(),
        day.closePrice(),
        day.faceValue(),
        day.tradedVolume(),
        day.numberOfTrades(),
        null);
  }

  private static long votes(Result result, PriceBasis basis) {
    return result.days().stream().filter(day -> day.vote().equals(Optional.of(basis))).count();
  }

  // ---------------------------------------------------------------- the report

  /** A population's figures: size, compared days, median gap and share within 25 bp. */
  private record Figures(int n, int compared, BigDecimal median, BigDecimal share) {}

  private record Row(Result result, Assessed day) {}

  private Figures report(List<Result> results, StringBuilder out) {
    List<Row> overlap = new ArrayList<>();
    List<Row> near = new ArrayList<>();
    for (Result result : results) {
      for (Assessed day : result.days()) {
        if (inBothFiles(day)) {
          overlap.add(new Row(result, day));
          if (nearReported(day)) {
            near.add(new Row(result, day));
          }
        }
      }
    }
    long bondDays = results.stream().mapToLong(result -> result.days().size()).sum();
    out.append("# Price basis validation (U-YLD-26, LLD 26.10)\n\n")
        .append(
            "Bonds %d, fgroup days %d, days in both files (population (a)) %d, population (c) %d.\n"
                .formatted(results.size(), bondDays, overlap.size(), near.size()))
        .append(
            "Gaps: |version 2 XIRR on the fgroup close − BSE's weighted average yield|, bp; "
                + "a day is compared when its XIRR is shown (no reason). \"Version 1\" is the "
                + "version 1 price convention (every close clean, `CLEAN`/`DEFAULT`) "
                + "on the version 2 "
                + "calculator, so with the version 2 cumulative rule.\n\n");

    out.append("## 1. Population (c), the target\n\n");
    Figures v2 = figures(near, Assessed::gapV2);
    table(
        out,
        List.of(
            Map.entry("version 2, decided basis", v2),
            Map.entry("version 1 price convention", figures(near, Assessed::gapV1))));
    out.append(
        "Target: median ≤ %s bp and at least %s%% within %s bp: **%s**.\n\n"
            .formatted(
                TARGET_MEDIAN_BP,
                TARGET_SHARE.multiply(HUNDRED).stripTrailingZeros().toPlainString(),
                WITHIN_BP,
                v2.n() > 0
                        && v2.median().compareTo(TARGET_MEDIAN_BP) <= 0
                        && v2.share().compareTo(TARGET_SHARE) >= 0
                    ? "met"
                    : "missed"));

    out.append("## 2. Basis agreement on (c)\n\n");
    int agree = 0;
    TreeMap<String, String> disagreeing = new TreeMap<>();
    for (Row row : near) {
      if (nearerAgrees(row)) {
        agree++;
      } else {
        disagreeing.merge(
            row.result().bond().isin(),
            pair(row.result().decision()) + " 1 day",
            (a, b) ->
                a.replaceFirst(" (\\d+) day.*", "")
                    + " "
                    + (Integer.parseInt(a.replaceAll(".* (\\d+) day.*", "$1")) + 1)
                    + " days");
      }
    }
    out.append(
        "Agreeing days %d of %d (%s).\n\n"
            .formatted(agree, near.size(), percent(agree, near.size())));
    disagreeing.forEach((isin, what) -> out.append("- `%s` %s\n".formatted(isin, what)));
    out.append('\n');

    out.append("## 3. Inference holdout (reported prices withheld)\n\n");
    int same = 0;
    int opposite = 0;
    int undecided = 0;
    StringBuilder holdoutRows = new StringBuilder();
    for (Result result : results) {
      PriceBasisDecision holdout = result.holdout();
      if (holdout == null) {
        continue;
      }
      String outcome;
      if (holdout.source() != PriceBasisSource.INFERRED) {
        undecided++;
        outcome = "undecided";
      } else if (holdout.basis() == result.decision().basis()) {
        same++;
        outcome = "agrees";
      } else {
        opposite++;
        outcome = "DISAGREES";
      }
      holdoutRows.append(
          "| `%s` | %s %d:%d | %s | %d | %s | %s | %s |\n"
              .formatted(
                  result.bond().isin(),
                  pair(result.decision()),
                  result.decision().sourceCleanDays(),
                  result.decision().sourceDirtyDays(),
                  pair(holdout),
                  holdout.inferredPoints(),
                  holdout.inferredSlope(),
                  holdout.inferredSlopeError(),
                  outcome));
    }
    out.append(
            "SOURCE decisions %d: agreements %d, disagreements %d, undecided %d.\n\n"
                .formatted(same + opposite + undecided, same, opposite, undecided))
        .append("| ISIN | decision clean:dirty | withheld | points | β | σβ | outcome |\n")
        .append("|---|---|---|---|---|---|---|\n")
        .append(holdoutRows)
        .append('\n');

    out.append("## 4. Vote distribution (r = (c − w) ÷ a, a ≥ 1.0, exact a)\n\n");
    histogram(out, results);

    out.append("## 5. Population (a), every day in both files (not asserted)\n\n");
    table(
        out,
        List.of(
            Map.entry("version 2, decided basis", figures(overlap, Assessed::gapV2)),
            Map.entry("version 1 price convention", figures(overlap, Assessed::gapV1))));

    out.append("## 6. Decisions per step, and bonds beyond 25 bp on (c)\n\n");
    Map<String, Integer> steps = new TreeMap<>();
    for (Result result : results) {
      steps.merge("step " + result.step() + " " + pair(result.decision()), 1, Integer::sum);
    }
    out.append("| step and decision | bonds |\n|---|---|\n");
    steps.forEach((step, n) -> out.append("| %s | %d |\n".formatted(step, n)));
    out.append("\nBonds of (c) with a version 2 gap above 25 bp:\n\n")
        .append(
            "| ISIN | decision | days above / compared | largest gap bp |\n|---|---|---|---|\n");
    Map<String, List<Row>> byBond = new TreeMap<>();
    near.forEach(
        row -> byBond.computeIfAbsent(row.result().bond().isin(), k -> new ArrayList<>()).add(row));
    byBond.forEach(
        (isin, rows) -> {
          List<BigDecimal> gaps =
              rows.stream().map(row -> row.day().gapV2()).filter(Objects::nonNull).toList();
          long above = gaps.stream().filter(gap -> gap.compareTo(WITHIN_BP) > 0).count();
          if (above > 0) {
            out.append(
                "| `%s` | %s | %d / %d | %s |\n"
                    .formatted(
                        isin,
                        pair(rows.getFirst().result().decision()),
                        above,
                        gaps.size(),
                        bp(gaps.stream().max(Comparator.naturalOrder()).orElseThrow())));
          }
        });
    out.append('\n');

    out.append("## 7. Range step (plan Q3 (B), step 5 of the rule since D-2a4)\n\n");
    rangeStep(out, results);

    out.append("## 8. The AC-5 bond, `%s`\n\n".formatted(AC5_BOND));
    results.stream()
        .filter(result -> result.bond().isin().equals(AC5_BOND))
        .findFirst()
        .ifPresentOrElse(
            result -> ac5(out, result),
            () -> out.append("Not in the inputs (no fgroup day or no NSDL files).\n"));
    return v2;
  }

  private void rangeStep(StringBuilder out, List<Result> results) {
    List<String> wouldDecide = new ArrayList<>();
    List<String> implausible = new ArrayList<>();
    int contradicted = 0;
    int decided = 0;
    for (Result result : results) {
      Optional<Assessed> latest =
          result.days().stream().filter(Assessed::builds).reduce((earlier, later) -> later);
      Assessed day = latest.orElse(null);
      if (day == null
          || day.accrued() == null
          || day.accrued().compareTo(PriceBasisDecider.MINIMUM_ACCRUED) < 0) {
        assertThat(result.step()).as("range step of " + result.bond().isin()).isNotEqualTo(5);
        continue;
      }
      YieldFigure clean =
          record(result.bond(), day.day(), PriceBasisDecision.cleanDefault()).xirr();
      YieldFigure dirty =
          record(
                  result.bond(),
                  day.day(),
                  new PriceBasisDecision(
                      PriceBasis.DIRTY, PriceBasisSource.INFERRED, null, 0, 0, 0, null, null))
              .xirr();
      BigDecimal coupon = result.bond().inputs().couponRate();
      BigDecimal dirtyValue = dirty.value();
      if (clean.reason() != YieldReason.OUT_OF_RANGE
          || dirty.reason() != null
          || coupon == null
          || dirtyValue == null
          || dirtyValue.subtract(coupon).abs().compareTo(PriceBasisDecider.RANGE_COUPON_GAP) > 0) {
        if (clean.reason() == YieldReason.OUT_OF_RANGE && dirty.reason() == null) {
          implausible.add(
              "| `%s` | %s | %s | %s |"
                  .formatted(
                      result.bond().isin(),
                      day.day().evidence().tradeDate(),
                      scaled(dirtyValue),
                      coupon == null ? "none" : coupon.toPlainString()));
        }
        assertThat(result.step()).as("range step of " + result.bond().isin()).isNotEqualTo(5);
        continue;
      }
      if (votes(result, PriceBasis.CLEAN) > 0) {
        assertThat(result.step()).as("range step of " + result.bond().isin()).isNotEqualTo(5);
        if (result.decision().source() == PriceBasisSource.SOURCE
            && result.decision().basis() == PriceBasis.CLEAN) {
          contradicted++;
        }
        continue;
      }
      if (result.step() >= 5) {
        assertThat(result.step()).as("range step of " + result.bond().isin()).isEqualTo(5);
        decided++;
      }
      wouldDecide.add(
          "| `%s` | %s | %s | %s | %s | %s |"
              .formatted(
                  result.bond().isin(),
                  day.day().evidence().tradeDate(),
                  scaled(day.accrued()),
                  pair(result.decision()),
                  scaled(clean.value()),
                  scaled(dirty.value())));
    }
    long stepFive = results.stream().filter(result -> result.step() == 5).count();
    assertThat(stepFive).as("bonds decided by the range step").isEqualTo(decided);
    out.append(
            ("The rule's step 5 decides %d bonds `DIRTY`/`INFERRED` "
                    + "(the bonds below that no earlier step decided). ")
                .formatted(decided))
        .append(
            "Would decide `DIRTY`: %d bonds. Bonds meeting the price conditions that a `SOURCE` "
                .formatted(wouldDecide.size()))
        .append(
            "`CLEAN` decision contradicts (so excluded by the no-opposing-vote condition): %d.\n\n"
                .formatted(contradicted))
        .append("| ISIN | latest building day | a | decision | XIRR on CLEAN | XIRR on DIRTY |\n")
        .append("|---|---|---|---|---|---|\n");
    wouldDecide.forEach(line -> out.append(line).append('\n'));
    out.append('\n')
        .append(
            ("Meeting the price conditions but excluded because the XIRR on DIRTY is more than %s "
                    + "from the coupon rate, or the bond has none (D-2a5): %d.\n\n")
                .formatted(PriceBasisDecider.RANGE_COUPON_GAP, implausible.size()))
        .append("| ISIN | latest building day | XIRR on DIRTY | coupon rate |\n")
        .append("|---|---|---|---|\n");
    implausible.forEach(line -> out.append(line).append('\n'));
    out.append('\n');
  }

  private static void ac5(StringBuilder out, Result result) {
    PriceBasisDecision decision = result.decision();
    out.append(
            ("Decision %s, step %d, clean:dirty votes %d:%d, points %d, β %s, σβ %s, "
                    + "evidence through %s.\n\n")
                .formatted(
                    pair(decision),
                    result.step(),
                    decision.sourceCleanDays(),
                    decision.sourceDirtyDays(),
                    decision.inferredPoints(),
                    decision.inferredSlope(),
                    decision.inferredSlopeError(),
                    decision.evidenceThrough()))
        .append("| trade date | builds | c | a | w (icdm) | r | vote | gap v2 bp |\n")
        .append("|---|---|---|---|---|---|---|---|\n");
    for (Assessed day : result.days()) {
      out.append(
          "| %s | %s | %s | %s | %s | %s | %s | %s |\n"
              .formatted(
                  day.day().evidence().tradeDate(),
                  day.builds(),
                  scaled(day.close()),
                  scaled(day.accrued()),
                  day.day().evidence().weightedAveragePrice() == null
                      ? "none"
                      : day.day().evidence().weightedAveragePrice(),
                  scaled(day.ratio()),
                  day.vote().map(Enum::name).orElse("none"),
                  day.gapV2() == null ? "none" : bp(day.gapV2())));
    }
    out.append('\n');
  }

  private static void histogram(StringBuilder out, List<Result> results) {
    int[] bins = new int[32];
    int votesClean = 0;
    int votesDirty = 0;
    int priced = 0;
    for (Result result : results) {
      for (Assessed day : result.days()) {
        BigDecimal ratio = day.ratio();
        if (ratio == null) {
          continue;
        }
        priced++;
        int bin =
            ratio
                    .add(BigDecimal.ONE)
                    .multiply(BigDecimal.TEN)
                    .setScale(0, RoundingMode.FLOOR)
                    .intValue()
                + 1;
        bins[Math.max(0, Math.min(31, bin))]++;
        votesClean += day.vote().equals(Optional.of(PriceBasis.CLEAN)) ? 1 : 0;
        votesDirty += day.vote().equals(Optional.of(PriceBasis.DIRTY)) ? 1 : 0;
      }
    }
    out.append(
            ("Days with c, w above 0 and a ≥ 1.0: %d; clean votes %d, dirty votes %d, "
                    + "no vote %d.\n\n")
                .formatted(priced, votesClean, votesDirty, priced - votesClean - votesDirty))
        .append("| r | days |\n|---|---|\n");
    for (int i = 0; i < bins.length; i++) {
      String label =
          i == 0
              ? "< -1.0"
              : i == 31 ? "≥ 2.0" : "[%.1f, %.1f)".formatted((i - 11) / 10.0, (i - 10) / 10.0);
      out.append("| %s | %d |\n".formatted(label, bins[i]));
    }
    out.append('\n');
  }

  private static Figures figures(
      List<Row> rows, java.util.function.Function<Assessed, @Nullable BigDecimal> gapOf) {
    List<BigDecimal> gaps = new ArrayList<>();
    for (Row row : rows) {
      BigDecimal gap = gapOf.apply(row.day());
      if (gap != null) {
        gaps.add(gap);
      }
    }
    gaps.sort(null);
    if (gaps.isEmpty()) {
      return new Figures(rows.size(), 0, BigDecimal.ZERO, BigDecimal.ZERO);
    }
    int middle = gaps.size() / 2;
    BigDecimal median =
        gaps.size() % 2 == 1
            ? gaps.get(middle)
            : gaps.get(middle - 1).add(gaps.get(middle)).divide(BigDecimal.TWO, CONTEXT);
    long within = gaps.stream().filter(gap -> gap.compareTo(WITHIN_BP) <= 0).count();
    return new Figures(
        rows.size(),
        gaps.size(),
        median,
        BigDecimal.valueOf(within).divide(BigDecimal.valueOf(gaps.size()), CONTEXT));
  }

  private static void table(StringBuilder out, List<Map.Entry<String, Figures>> rows) {
    out.append("| rules | days | compared | median abs gap bp | within 25 bp |\n")
        .append("|---|---|---|---|---|\n");
    for (Map.Entry<String, Figures> row : rows) {
      Figures f = row.getValue();
      out.append(
          "| %s | %d | %d | %s | %s |\n"
              .formatted(
                  row.getKey(),
                  f.n(),
                  f.compared(),
                  bp(f.median()),
                  f.share().multiply(HUNDRED).setScale(1, RoundingMode.HALF_EVEN) + "%"));
    }
    out.append('\n');
  }

  /** Both files: a positive fgroup close and face value, and icdm's price and yield. */
  private static boolean inBothFiles(Assessed day) {
    BasisEvidenceDay evidence = day.day().evidence();
    return day.close() != null
        && day.close().signum() > 0
        && evidence.weightedAveragePrice() != null
        && day.day().reportedYieldPercent() != null;
  }

  /** Population (c): the close within 0.25 per ₹100 of {@code w} or of {@code w + a}. */
  private static boolean nearReported(Assessed day) {
    BigDecimal close = Objects.requireNonNull(day.close());
    BigDecimal reported = Objects.requireNonNull(day.day().evidence().weightedAveragePrice());
    return close.subtract(reported).abs().compareTo(NEAR) <= 0
        || (day.accrued() != null
            && close.subtract(reported.add(day.accrued())).abs().compareTo(NEAR) <= 0);
  }

  /** The decided basis is the one whose price the close is nearer (a tie agrees with either). */
  private static boolean nearerAgrees(Row row) {
    BigDecimal close = Objects.requireNonNull(row.day().close());
    BigDecimal reported = Objects.requireNonNull(row.day().day().evidence().weightedAveragePrice());
    BigDecimal accrued = row.day().accrued() == null ? BigDecimal.ZERO : row.day().accrued();
    int cleanNearer =
        close.subtract(reported).abs().compareTo(close.subtract(reported.add(accrued)).abs());
    boolean clean = row.result().decision().basis() == PriceBasis.CLEAN;
    return cleanNearer == 0 || (clean == cleanNearer < 0);
  }

  private static String pair(PriceBasisDecision decision) {
    return decision.basis() + "/" + decision.source();
  }

  private static String percent(int part, int whole) {
    return whole == 0
        ? "n/a"
        : BigDecimal.valueOf(part * 100L)
                .divide(BigDecimal.valueOf(whole), 1, RoundingMode.HALF_EVEN)
            + "%";
  }

  private static String bp(BigDecimal value) {
    return value.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
  }

  private static String scaled(@Nullable BigDecimal value) {
    return value == null ? "none" : value.setScale(4, RoundingMode.HALF_EVEN).toPlainString();
  }

  private static boolean positive(@Nullable BigDecimal value) {
    return value != null && value.signum() > 0;
  }

  // ---------------------------------------------------------------- the inputs

  /** The bonds of {@code inputs.csv} (kinds B, F, D; see extract_inputs.py), by ISIN. */
  private static Map<String, Bond> bonds() throws IOException {
    Map<String, CSVRecord> heads = new TreeMap<>();
    Map<String, List<StoredCashFlow>> flows = new TreeMap<>();
    Map<String, List<Day>> days = new TreeMap<>();
    Instant start = Instant.parse("2026-12-20T00:00:00Z");
    try (InputStream in =
            Objects.requireNonNull(
                PriceBasisValidationTest.class.getResourceAsStream(
                    "/fixtures/yield/price-basis/inputs.csv"));
        Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
      for (CSVRecord row :
          CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get().parse(reader)) {
        String isin = row.get("isin");
        switch (row.get("kind")) {
          case "B" -> heads.put(isin, row);
          case "F" ->
              flows
                  .computeIfAbsent(isin, k -> new ArrayList<>())
                  .add(
                      new StoredCashFlow(
                          text(row.get("event")),
                          date(row.get("due_date")),
                          date(row.get("record_date")),
                          decimal(row.get("amount")),
                          decimal(row.get("new_face_value")),
                          start.plusSeconds(Long.parseLong(row.get("order")))));
          case "D" ->
              days.computeIfAbsent(isin, k -> new ArrayList<>())
                  .add(
                      new Day(
                          new BasisEvidenceDay(
                              Objects.requireNonNull(date(row.get("date"))),
                              decimal(row.get("close")),
                              decimal(row.get("face_value")),
                              integer(row.get("volume")),
                              integer(row.get("trades")),
                              decimal(row.get("wap"))),
                          decimal(row.get("turnover")),
                          decimal(row.get("way"))));
          default -> throw new IllegalStateException("unknown kind " + row.get("kind"));
        }
      }
    }
    Map<String, Bond> bonds = new TreeMap<>();
    heads.forEach(
        (isin, head) -> {
          List<Day> history = days.getOrDefault(isin, List.of());
          assertThat(history.stream().map(day -> day.evidence().tradeDate()).distinct().count())
              .as("one fgroup row a day for " + isin)
              .isEqualTo(history.size());
          bonds.put(
              isin,
              new Bond(
                  isin,
                  new YieldInputs(
                      flows.getOrDefault(isin, List.of()),
                      date(head.get("allotment")),
                      date(head.get("redemption")),
                      percentAsDecimal(head.get("coupon"))),
                  history));
        });
    return bonds;
  }

  /** The stored percent as {@code coupon_rate_value ÷ 100}, as the persistence adapter reads it. */
  private static @Nullable BigDecimal percentAsDecimal(String value) {
    return value.isEmpty() ? null : new BigDecimal(value).movePointLeft(2);
  }

  private static @Nullable String text(String value) {
    return value.isEmpty() ? null : value;
  }

  private static @Nullable LocalDate date(String value) {
    return value.isEmpty() ? null : LocalDate.parse(value);
  }

  private static @Nullable BigDecimal decimal(String value) {
    return value.isEmpty() ? null : new BigDecimal(value);
  }

  private static @Nullable BigInteger integer(String value) {
    return value.isEmpty() ? null : new BigInteger(value);
  }
}
