# 0029 — Yield calculation version 2: price basis, cumulative rule and validation

Date: 2026-12-22
Status: accepted (G2 approved 2026-12-22; [design](../specs/yield-price-basis-hld.md)). The cumulative rule's "final redemption" is the shared rule of [0031](0031-partial-redemption-as-final.md) since calculation version 3

## Context

Two defects of calculation version 1 change stored figures. The price basis is decision 0028. The cumulative rule of LLD 24.3 step 3 called a bond "paid at maturity" only when no coupon date, past or future, differed from its final redemption date, so a cumulative bond with one stale past interest entry in NSDL accrued years of interest from it on top of a price that already holds them: `INE039A09OG1` (IFCI, close ₹18,199 on 2026-12-17, ₹18,618 due 2027-02-15) shows `OUT_OF_RANGE` instead of about 15%. The owner's answer of 2026-12-22: treat a bond whose future interest falls only on its maturity date as cumulative, ignoring interest entries before settlement. Read literally, that would also stop a regular bond in its final coupon period from accruing (an annual bond six months from maturity would show about double its yield), so the design adds a test of the final period (open question Q2 of the plan).

## Decision

- `BondYieldCalculator.VERSION` becomes 2: the price basis of decision 0028, and the cumulative rule: a bond is cumulative at settlement when every coupon date after it is its final redemption's due date and the final interest period is not a regular one (no earlier coupon date, or the latest earlier one more than 375 days before, or a final interest above 0.50 a year of the remaining principal). It accrues 0 and its street yield compounds yearly (LLD 24.3 to 24.5).
- Validation before task D-2b freezes the thresholds, and so before the recompute (requirement AC-8): an offline harness (`PriceBasisValidationTest`, `fixtures/yield/price-basis/`, LLD 26.10) over the retained archives and the two local ones. The target (median at most 10 bp, at least 80% within 25 bp between the version 2 XIRR on the `fgroup` close and BSE's weighted average yield) is asserted on population (c), accepted at G2 on 2026-12-22 (plan Q1): the bonds and days whose close is within 0.25 per ₹100 of BSE's price or of BSE's price plus accrued interest, whatever basis was decided, so the population does not depend on the decision under test. Reported beside it: the share of (c) whose decided basis matches the nearer price; an inference holdout (each `SOURCE` bond decided again without its reported prices); the vote distribution with exact accrued interest; the whole overlap (population (a)). Plus the owner's spot check of 10 bonds on BSE's site. The harness also reports, always, the bonds a range step would decide (plan Q3). It runs outside CI by its own target. Results go into the fixture README and the plan before task D-2b merges, while thresholds can still change at no version cost; if the target is missed, D-2b does not merge and the owner decides (thresholds, removing the price-path step, or stopping). The recompute follows D-2b.
- After the release the owner runs "Recompute yields" once; afterwards no record keeps version 1.

## Consequences

- LLD sections 24.3, 24.4, 24.5, 24.7, 24.8 and 26.10; golden and real-bond fixtures gain cumulative cases with a stale past entry, final-period regular bonds, and `INE039A09OG1`, `INE027E07AL1` and `INE020B07GX4` (in place of `INE532F07GZ4`, which has no NSDL file; amended by the owner 2026-12-23).
- Records computed between the deploy of version 2 and the recompute mix versions 1 and 2; the read API sends each record's `calculationVersion`.
- Tests U-YLD-17, U-YLD-19, U-YLD-26, I-YLD-13; U-YLD-04 to U-YLD-06 extended.
