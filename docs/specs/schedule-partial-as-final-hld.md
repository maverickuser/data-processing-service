# Partial redemption as final and schedule amount fixes — high-level design

Status: accepted (G2 passed 2026-12-24) · Requirements: [requirement.md](../plans/completed/schedule-partial-as-final/requirement.md) and [requirement-amount-fixes.md](../plans/completed/schedule-partial-as-final/requirement-amount-fixes.md) (G1 approved 2026-12-24) · Plan: [schedule-partial-as-final.md](../plans/completed/schedule-partial-as-final.md) · Decision: [0031](../decisions/0031-partial-redemption-as-final.md)

This document is authoritative for the design of the feature. It amends the [bond-yield HLD](bond-yield-hld.md) (reason list) and the [yield-price-basis HLD](yield-price-basis-hld.md) only through the LLD; the [LLD](structured-file-processing-lld.md) section 24 (24.1, 24.2, 24.3 steps 2, 2a, 3, 5.0, 5.3 and 5.5, 24.7, 24.8, 24.9, 24.11) and section 26 (26.3, 26.4, 26.5) are authoritative for behaviour. Only this repository changes; bond-screener-web and data-fetch-service are not touched.

## 1. Problem and goals

About 35 to 44 traded amortising bonds have NSDL schedules whose every repayment, the last included, is labelled "Partial Redemption", although the repayments add up to the outstanding face value. Calculation version 2 needs a `FULL_REDEMPTION` among the kept payments, so these bonds are `INCONSISTENT_SCHEDULE` ("Schedule unclear"). Goals:

- The kept partial redemption that brings the summary's face value to zero, within ₹0.01 per kept partial redemption, is the final redemption, and the yield computes (AC-1, AC-2); every other check is unchanged (AC-3, AC-4, AC-5).
- One final-redemption rule feeds the date checks, the short-final-period exemption and the cumulative test (AC-6).
- For a given price-basis decision, summaries that compute in version 2 keep identical figures; a bond's decision can move when newly building days add evidence (checked at the recompute); calculation version 3 (AC-7, AC-8).
- Proven issue-level amounts are scaled to one bond and the bond runs every check (AC-B1 to AC-B3; AC-B4 dropped at design review: a scaled schedule is never promoted); a known redemption total below half the face value is `MISSING_FUTURE_AMOUNTS` (AC-A1, AC-A2); bonds computing today are unchanged (AC-S1).
- The bond page and the APIs do not change (AC-9, AC-S3); the yield log lines count promoted, scaled and low-total records (AC-10, AC-S2); the owner's recompute moves roughly 35 to 44 bonds out of `INCONSISTENT_SCHEDULE` with no `CALCULATION_ERROR` (AC-11).

## 2. Non-goals

Changing NSDL ingest, the stored cash flows, the cash-flow read model or the bond page's labels, amounts and face value (per-bond amounts on the page are a follow-up); a final repayment stated only as a total; schedules without any redemption entry; payments after the final redemption; perpetual bonds; any price-basis threshold.

## 3. Context

`YieldCashFlows.build` (LLD 24.3) resolves a bond's payments once (`ResolvedPayments`, steps 1 and 2), keeps those the buyer receives (step 4) and checks reasons in order (step 5). Step 5.3's `datesAndKindsAreConsistent` refuses a summary whose kept payments hold no `FULL_REDEMPTION`; this runs before `MISSING_FUTURE_AMOUNTS` and the amount checks. Two other rules read "the latest full redemption": `ResolvedPayments.clusters` (a payment of another kind due on that date is a short final period and never joins a cluster; per bond, no face value available) and `AccrualTimeline.cumulativeAt` (decision 0029). The calculator reads payment totals, never `CashFlowScheduler`'s principal split (LLD 24.2). The summary's `face_value` is BSE's outstanding face value. The price-basis decider (LLD 26.4) uses `AccrualTimeline.buildsAt` to find building days.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package | Component | Change |
|---|---|---|---|
| data-processing-service | `bondyield.domain` | `FinalRedemption` (record) | New. `of(payments)`: latest `FULL_REDEMPTION`, else latest `PARTIAL_REDEMPTION`, else empty (no face value). `partialConfirmedBy(kept, faceValue, stepOneFinal)`: the tolerance walk (partial final redemptions only) of LLD 24.3 step 5.3, with the step 1 final redemption (`ResolvedPayments.exemptionFinalRedemption()`) for condition (d) |
| data-processing-service | `bondyield.domain` | `IssueLevelScale` (record) | New. Proves an issue-level schedule without dividing (kept `FULL_REDEMPTION`; `R.remainder(face) = 0`, `k` above 5; every redemption's paise divisible by `k`; `|i × m − k × face × c| ≤ 0.05 × k × face × c`; not zero-coupon, cumulative, `AT_MATURITY` or `OTHER`); never throws. `k` is the number of bonds the issue-level amounts cover. `ResolvedPayments.scaledBy(k)` divides every resolved payment, so coupons, kept payments and accrual read one scaled set |
| data-processing-service | `bondyield.domain` | `ResolvedPayments` | Changed. Holds the bond's `FinalRedemption` (from the resolved payments); the cluster exemption keys on `FinalRedemption.of` of the step 1 payments and the final redemption's kind (identical for bonds with a full redemption); holds `finalRedemption` (resolved) and `exemptionFinalRedemption` (step 1) for condition (d); `scaledBy(k)` returns the scaled copy of every resolved payment (kept redemptions exactly, other amounts at 25 digits, never throws) |
| data-processing-service | `bondyield.domain` | `YieldCashFlows` | Changed. Step 5.0 scales, step 5.3 reads the kept final redemption (full, or confirmed partial), step 5.5 gives `MISSING_FUTURE_AMOUNTS` below half the face; new `partialAsFinal()`, `scaled()`, `lowRedemptionTotal()` |
| data-processing-service | `bondyield.domain` | `AccrualTimeline` | Changed. `cumulativeAt` keys on `ResolvedPayments`' final redemption; per-day methods reading a coupon amount take the day's face value and apply the same scale (`PriceBasisDecider` passes it) |
| data-processing-service | `bondyield.domain` | `BondYieldCalculator`, `BondYieldRecord` | `VERSION` 3; the record carries `partialAsFinal`, `scaledAmounts`, `lowRedemptionTotal`, not stored |
| data-processing-service | `publication.domain` | `YieldCounts` | Gains the three counts; `logFields()` appends them |
| data-processing-service | `bondyield.application` | `ContainedCalculation` | `countsOf` counts them |
| data-processing-service | `bondyield.application` | `RecomputeStoredYields.Batch` | Sums the three counts over its summaries for the `Yield recompute batch` line (LLD 24.9) |
| data-processing-service | `bondyield.domain` | `YieldInputs` | Javadoc corrected: since version 3 `BondYieldCalculator` reads `couponRate` for the scaling's coupon cross-check (step 5.0), no figure is computed from it |

No new package, port, adapter, dependency edge, migration, contract, OpenAPI or Terraform change.

### 4.2 Data flow

```mermaid
flowchart TD
  T[Bhavcopy, NSDL publish, reported trades or owner recompute] --> L[Lock security row, read inputs and summaries]
  L --> R[ResolvedPayments.of: latest per event, clusters, FinalRedemption.of per bond]
  R --> K[Kept payments after settlement S]
  K --> SC{Kept FULL, R mod face = 0, k > 5, paise of each redemption divisible by k, abs of i x m - k x face x c within 5 percent?}
  SC -- yes --> SA[Divide every resolved payment by k (scaledBy), scaledAmounts]
  SC -- no --> F
  SA --> F{Kept FULL_REDEMPTION?}
  F -- yes --> V2[Version 2 checks unchanged]
  F -- no --> C{Final redemption is PARTIAL, all kept partial amounts known, face value above 0, running total first reaches face - t on the final date and is at most face + t}
  C -- no --> X[INCONSISTENT_SCHEDULE, as version 2]
  C -- yes --> P[Promoted final redemption, partialAsFinal]
  P --> D{Payment after it, or 15+ days from redemption_date?}
  D -- yes --> X
  D -- no --> M[Missing amount: MISSING_FUTURE_AMOUNTS]
  M --> NG{Negative amount?}
  NG -- yes --> X
  NG -- no --> LT{R below 0.5 x face?}
  LT -- yes --> LM[MISSING_FUTURE_AMOUNTS, lowRedemptionTotal]
  LT -- no --> BD[Above 5 x face or several fulls inconsistent: INCONSISTENT_SCHEDULE; otherwise pass]
  V2 --> M
  BD --> S[Accrual and cumulative test on the same final redemption, solve XIRR, street, VWAP]
  S --> W[Upsert version 3 records in the same transaction]
  W --> G[Log outcome counts with partialAsFinal; YieldComputation metric unchanged]
  S -. RuntimeException .-> E[ContainedCalculation: CALCULATION_ERROR, existing alarm]
```

The per-bond rule and the per-summary confirmation cannot disagree on a stored figure: the confirmation is only true on the per-bond date, and an unconfirmed partial final redemption always refuses at step 5.3, so the cumulative test's answer on such a day never reaches a figure. The price-basis decider reads `cumulative` only on building days (LLD 26.4).

### 4.3 Interfaces and contracts

| Interface | Change | Compatibility |
|---|---|---|
| Read OpenAPI (`yieldToMaturity`, details) | None. `calculationVersion` (minimum 1) carries 3; NSDL's labels and the face value are sent as today | A new value of an existing integer field (schema minimum 1); no schema change |
| Processing contracts, submission OpenAPI, events | None | — |
| Log lines `Yields recorded`, `Yields recomputed`, `Yield recompute batch` (and every line that prints `YieldCounts.logFields()`) | Fields `partialAsFinal`, `scaledAmounts`, `lowRedemptionTotal` appended | Additive; no consumer parses them |

### 4.4 Data and state

No schema change; stored cash flows are never rewritten (scaling is per calculation). `security_yields.calculation_version` becomes 3 on every rewritten record; the V15 and V17 checks (`>= 1`, `>= 2`) allow it. `security_price_bases.calculation_version` holds the version of the release that last wrote the row (LLD 26.3): an unchanged decision with unchanged evidence keeps 2, which is correct because no threshold changed. Between the deploy and the recompute, records mix versions 2 and 3.

## 5. Alternatives considered

- **Relabel at NSDL ingest** (store the zeroing partial as `FULL_REDEMPTION`). Rejected by the owner: it changes stored source data and the bond page, needs a contract version and reprocessing, and cannot use the summary's outstanding face value, which changes over time.
- **Give `ResolvedPayments` a face value** so the exemption uses the confirmed date directly. Rejected: resolution is per bond and runs once for many settlement dates and face values (`AccrualTimeline`, the decider's run reuse); a face-dependent resolution would resolve per summary and break the reuse that keeps I-YLD-07 within its gates. The face-free "latest partial" date plus a confirmation that must land on it gives the same answer for every computed record.
- **Scale issue-level schedules at NSDL ingest, or by the bond's issue size.** Rejected: ingest would change stored source data and the page; the issue size is a separate field NSDL fills inconsistently, while the whole factor, exact redemptions and the coupon cross-check prove the unit from the schedule itself.
- **Keep `INCONSISTENT_SCHEDULE` for low totals.** Rejected: the schedule is not inconsistent, the principal is missing; `MISSING_FUTURE_AMOUNTS` ("Not yet published") is the honest reason and needs no new enum.
- **Decision 0032 for the amount fixes.** Rejected: one calculation version, one recompute and one ordered check sequence; two records would each describe a version that never runs alone.
- **A relative tolerance** (for example 0.01% of face). Rejected by the owner in favour of one paisa per instalment, which matches how three-instalment schedules round (₹333.33 × 3).
- **Promote the latest partial whatever the running total** (or tolerate later payments). Rejected: it would compute yields from schedules that over- or under-state principal, against "never a value from incomplete or over-face amounts".

## 6. Non-functional design

### 6.1 Observability

`partialAsFinal`, `scaledAmounts` and `lowRedemptionTotal` counts on the yield log lines (LLD 24.9; U-YLD-31, U-YLD-34, U-YLD-13, I-YLD-14); counts only, no ISIN added, no amount. No new metric or dimension: `YieldComputation{Outcome}` already shows the move from `INCONSISTENT_SCHEDULE` to `AVAILABLE`. No new alarm: `yield-calculation-errors` covers calculation errors (requirement). Runbook: LLD 24.8 "When" names the version 3 recompute; 24.8's "Afterwards" applies unchanged.

### 6.2 Reliability

No new failure mode outside the calculation; any defect is contained per summary by `ContainedCalculation` and raises the existing alarm. Exact `BigDecimal` with inclusive bounds (U-YLD-28). Idempotent: a record depends on the same inputs plus the version (LLD 24.7). Recompute is resumable as today.

### 6.3 Performance and capacity

Two extra passes over the kept payments per build (scaling and the promotion walk, O(kept payments)), no I/O; the scale is computed per build, since it depends on the summary's face value. Gate: I-YLD-07 unchanged (file 4 s, recompute 1.5 s at the median of three warm passes); `load.yml` reruns it because D-1a and D-1b touch `bondyield/**`. The decider's run reuse stays valid (confirmation depends on the kept payments and the face value, both in the run key, LLD 26.4).

### 6.4 Security and data

No new data, table, IAM statement or secret. The log field is a count. Not applicable: authentication, encryption and retention are unchanged because nothing new is stored or exposed.

### 6.5 Compatibility and rollout

No contract change, so no queue condition; no migration. Price-basis thresholds unchanged (frozen since D-2b2); the decider's building days change only for promoted bonds and scaled issue-level bonds (both start to build; low-total bonds still do not), whose per-day accrued interest uses the scaled amounts; the recompute reviews their decisions as any run does (`BASIS_CHANGED` recomputes them). Rollback: revert the D-1b merge (deploys version 2 again) and rerun the recompute; the records then return to version 2.

## 7. Test strategy

| Acceptance criterion or failure mode | Unit | Integration | Other |
|---|---|---|---|
| AC-1 promotion computes | U-YLD-28, U-YLD-06 (`INE148I07WM8`) | I-YLD-14 | — |
| AC-2 tolerance, inclusive, totals | U-YLD-28, U-YLD-06 (`INE148I07TG6`, `INE939X07267`, `INE06WU07064`) | — | — |
| AC-3 15-day check | U-YLD-29, U-YLD-06 (`INE148I07NV8`) | — | — |
| AC-4 payment after promoted | U-YLD-29 | — | — |
| AC-5 missing amounts | U-YLD-28 | — | — |
| AC-6 shared rule | U-YLD-27, U-YLD-30 | — | — |
| AC-7 unchanged figures | U-YLD-31, U-YLD-04 to U-YLD-06 | — | — |
| AC-8 version 3 | U-YLD-31 | I-YLD-14 | — |
| AC-9 no API change | — | existing I-READ and I-SCR unchanged | smoke S-06 to S-08 at release |
| AC-10 log count | U-YLD-31, U-YLD-13 | I-YLD-14 | — |
| AC-B1 to AC-B3 scaling (AC-B1 narrowed to `k` above 5 because AC-S1 forbids changing bonds that compute today; no version 2 `AVAILABLE` bond with whole `k` 2 to 5 passes the proofs on the 2026-12-24 snapshots; AC-B4 dropped) | U-YLD-32, U-YLD-06 (`INE540P07475`, `INE658F08458`, `INE848E07567`, `INE134E07562` compute; `INE039A09OX6`, `INE549K07IV3`, `INE530B08110`, `INE538L07528`, `INE526R07017` refused) | I-YLD-14 | — |
| AC-A1, AC-A2 low total | U-YLD-33, U-YLD-06 (`INE05F407EK1`, `INE0IID07801`) | I-YLD-14 | — |
| Scaling and price basis | U-YLD-34 | — | — |
| AC-S2 counts | U-YLD-31, U-YLD-34, U-YLD-13 | I-YLD-14 | — |
| AC-11, AC-S4 production counts | — | — | owner's recompute answer, recorded in the plan |
| Performance | — | I-YLD-07 (`load.yml`) | — |

New IDs: U-YLD-27 to U-YLD-34, I-YLD-14 ([testing strategy](../engineering/testing-strategy.md)).

## 8. Rollout and merge order

One repository. Each merge to `main` runs `deploy.yml` (production) and then `smoke.yml`.

1. **D-0** this design (`docs/schedule-partial-as-final`): documents only; deploy changes nothing.
2. **D-1a** pure types `FinalRedemption` and `IssueLevelScale`, unwired (`VERSION` 2, no behaviour change); `ci.yml` and `load.yml` on the PR; merge deploys nothing visible.
3. **D-1b** (stacked on D-1a) wiring of all three rules, `VERSION` 3, counts, fixtures; merge deploys version 3. The version bump is only here so that no deployed release runs a new rule under version 2, and one recompute covers all three rules.
4. **R-RECOMPUTE** (owner, once): after D-1b's Deploy and Smoke are green and the head of `main` is the deployed commit, Actions, "Recompute yields" on `main`, not between 20:00 and 22:00 IST, no deploy pending and no merge to this repository during the run. AC-11 and AC-S4 are measured per bond: the public screener list is recounted (each bond's latest `ytm.reason`) once just before the run and once after the screener copy has refreshed (up to an hour after it); the run's own counts and sums are record-level and recorded as records. Expected per-bond change and checked ISINs: [simulated-isins.md](../plans/completed/schedule-partial-as-final/simulated-isins.md).
5. **D-2** close: plan to `completed/`, status file.

No feature flag (a version change is the switch). Rollback as 6.5.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| A partial-only schedule that is wrong but sums to the face value computes a wrong yield | The running total must first reach the summary's outstanding face, within one paisa per instalment, exactly on the final date; the step 1 and resolved final dates must agree (condition (d)); the promoted payment must be within 15 days of `redemption_date` |
| The per-bond final date and the per-summary confirmation drift apart in a later change | `FinalRedemption` is the only type that answers it; U-YLD-30 asserts agreement on every settlement date of a fixture |
| Newly building days change price-basis decisions of these bonds | Thresholds unchanged; the recompute reviews and recomputes them; the plan records `BASIS_CHANGED` counts from the recompute answer |
| Records mix versions 2 and 3 until the recompute | The read API sends `calculationVersion`; the owner runs the recompute right after Smoke |
| A schedule is scaled by a coincidental whole factor | After scaling, the sum-to-face test and the band prove nothing (the scaled total equals face by construction), so the evidence is only the three proofs (whole `k` above 5, every redemption a whole number of paise per bond, coupon within ±5%) plus a named `FULL_REDEMPTION`; a scaled schedule is never promoted; any failure leaves it refused |
| A non-terminating division throws inside the publication | No proof divides (`remainder`, `divideToIntegralValue`, `movePointRight`); the only division is the coupon quotient at 25 digits; U-YLD-32 runs `INE526R07017` through the calculator and the decider |
| The decider reads unscaled coupons for a scaled bond | Its per-day methods take the face value and apply the same `IssueLevelScale`; U-YLD-34 asserts agreement with the record |
| The simulated 35–44 differs in production | AC-11 says "roughly"; the plan records the actual counts; a shortfall is analysed, not patched in this feature |

Open questions: none.
