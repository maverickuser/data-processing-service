# Redemption units and other refused schedules — high-level design

Status: proposed · Requirement: [requirement.md](../plans/active/derived-repayments/requirement-redemption-units.md) (G1, 2026-12-25) · The `docs/redemption-units` plan is retired. Plan: [derived-repayments.md](../plans/active/derived-repayments.md) · Decision: [0034](../decisions/0034-redemption-units-second-pass.md)

This document covers the design across the feature, which touches this repository only. The [LLD](structured-file-processing-lld.md) sections 24.1, 24.3, 24.8 to 24.11 and 26.4 are authoritative for behaviour.

## 1. Problem and goals

Some bonds show no yield, or the wrong reason, although their stored schedule can be read. Goals:

- AC-1: the seven redemption-in-many-bonds schedules compute, the redemption read as the face value; `INE530B08110` and `INE321N07418` stay refused.
- AC-2: `INE540P07343`, `07467` and `07384` are scaled after their repayments; `INE540P07509` stays refused.
- AC-3: `INE549K07DU6` is no longer refused; `INE020B07IG5` and `IH3` only when section 28 corrects their final coupon.
- AC-4: the redemption date tolerance is 16 days; `INE741K07504` still has no yield ("Not yet published").
- AC-5: missing partial amounts show "Not yet published".
- AC-6: no bond that computes today changes.
- AC-7: one new calculation version (shared with decision 0040, expected 7) and one owner recompute.

`INE918K07FU8`, `INE06WU07098`, `INE296Q07100` and the other unexported bonds are not claimed by this design.

## 2. Non-goals

No change to stored data, the bond page, contracts, read OpenAPI, the web site, Terraform or the schema. No correction of NSDL day and month swaps. No per-ISIN rule.

## 3. Context

`YieldCashFlows.build` (LLD 24.3) resolves moved payments, scales proven issue-level amounts (step 5.0, only before any repayment) and refuses with a reason. The yield records are written by the bhavcopy and NSDL publications and the `yield-recompute` function (LLD 24.7, 24.8). `PriceBasisDecider` uses the days that build as evidence (LLD 26.4).

## 4. Design

### 4.1 Components and responsibilities

All in `data-processing-service`, package `bondyield.domain` unless named.

| Component | Responsibility | New or changed |
|---|---|---|
| `ScheduleRules` | Which pass is running | new |
| `UnitRedemption` | Proofs for reading the redemption as the face value | new |
| `YieldCashFlows` | Standard pass, then second pass for a refusal (`INCONSISTENT_SCHEDULE` or `MISSING_FUTURE_AMOUNTS` only); second-pass checks of step 5.3; `unitRedemption` | changed |
| `ResolvedPayments` | Date of the latest tie; ignoring implausible record dates; replacing the redemption amount | changed |
| `IssueLevelScale`, `AccrualTimeline` | Part-repaid proof; `relaxed()` | changed |
| `PriceBasisDecider` | Second-pass days only for a bond with no standard day | changed |
| `BondYieldCalculator`, `BondYieldRecord` | new `VERSION`; flag | changed |
| `publication.domain.YieldCounts` | `unitRedemptions` | changed |

No new package, port, adapter or dependency edge.

### 4.2 Data flow

```mermaid
flowchart TD
  T[bhavcopy, NSDL publish or owner recompute] --> D[price basis decision]
  D --> S[standard pass, LLD 24.3]
  S -->|cash flows| Y[solve, proximity rule, store the new version]
  S -->|any other reason| R[store reason]
  S -->|inconsistent or missing amounts| P[second pass]
  P -->|cash flows| Y
  P -->|reason| R
  S -.->|calculation throws| E[CALCULATION_ERROR, existing alarm]
```

### 4.3 Interfaces and contracts

No change. No new reason value; `INCONSISTENT_SCHEDULE` and `MISSING_FUTURE_AMOUNTS` are already in read OpenAPI 1.11.0 and shown by the site. The log lines gain the field `unitRedemptions` (additive).

### 4.4 Data and state

No migration. `security_yields.calculation_version` becomes the new version. Stored cash flows are not written.

## 5. Alternatives considered

**Change the rules in place.** Shorter, but an ignored record date or ignored tie could then change a day that computes today; only a data comparison would show it. Rejected for the two passes.

**Correct the stored amounts or dates.** Would change the bond page and overwrite NSDL's data. Rejected by the requirement.

**Let second-pass days join every bond's price-basis evidence.** As version 3 did. It could move the basis, and so figures, of days that compute today. Rejected.

**A list of ISINs.** Not explainable and silently stale. Rejected.

## 6. Non-functional design

### Observability
`unitRedemptions` on `Yields recorded`, `Yields recomputed` and `Yield recompute batch` (LLD 24.9). `scaledAmounts` covers the part-repaid bonds. Metric `YieldComputation` and alarm `yield-calculation-errors` unchanged, as is the recompute runbook (LLD 24.8). No new alarm: a refusal is a data condition. Tracing: not applicable, no new boundary.

### Reliability
Pure calculation inside `ContainedCalculation`; a defect becomes `CALCULATION_ERROR` for that bond. Idempotency, locking, lock timeout and resume are those of LLD 24.7 and 24.8. No new outbound call, so no new timeout or retry. Divisions are avoided in the new proofs.

### Performance and capacity
The second pass runs only for refused days, in memory, without a query, so at most twice the cash-flow building for those days. Existing gates of I-YLD-07 (4 s file, 1.5 s recompute) apply; `load.yml` runs on the code PR. No new resource or cost.

### Security and data
Not applicable beyond existing rules: no IAM, input, endpoint or secret change; public market data only; logs add a count, never an ISIN, price or amount.

### Compatibility and rollout
Contracts and schema unchanged by this part; the previous release reads the new records. No setting and no pending production value. Section 8 gives order and rollback.

## 7. Test strategy

| Criterion or failure mode | Unit (small) | Integration (medium) |
|---|---|---|
| AC-1, wrong reading of an amount | U-YLD-41 | I-YLD-17 |
| AC-2, stale face value | U-YLD-42 | I-YLD-17 |
| AC-3 | U-YLD-43, U-YLD-44 | |
| AC-4 | U-YLD-45 | |
| AC-5 | U-YLD-46 | |
| AC-6, a moved figure or basis | U-YLD-47, U-YLD-48 | I-YLD-17 |
| AC-7, recompute | | I-YLD-17 (and existing I-YLD-08, I-YLD-13) |

Architecture tests unchanged; I-YLD-07 is the load test. Release: existing smoke; then the owner-run recompute and the per-bond check R-CHECK of the plan.

## 8. Rollout and merge order

One repository. The order is in the derived-repayments plan (task T1 builds this part unwired, T4 turns it on). Each merge to `main` runs `deploy.yml` and then `smoke.yml`; `load.yml` runs on the T1 and T4 pull requests. After D-1 is deployed the owner runs `recompute-yields.yml`, not between 20:00 and 22:00 IST. No feature flag. Rollback: revert T4 and run the recompute again. Price-basis decisions stored for bonds that had no standard day are reviewed again by that recompute.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| A multiplied redemption was in truth a premium or another payment | Exact multiple above 5, every coupon against the rate, one redemption, price bound; refused otherwise |
| `INE020B07IG5` and `IH3` store a face value plus a full year's coupon for a part period | Computed only on the coupon section 28 proves |
| Past coupons of `INE818W08123`, `INE0LWH07179`, `INE836B07857` and their record dates were not available offline; a mismatch leaves them refused | R-CHECK lists each bond's outcome |
| A part-repaid schedule's first repayment has no earlier stored face value to prove its drop | Two or more repaid rows required, divisibility and latest face value checked |
| Older days of a fixed bond before its implausible record date already computed; their basis is kept, so newly computed days use that basis | Intended (AC-6); R-CHECK reads each bond |
| The 16-day tolerance also admits bonds the owner did not name (`INE244L07168`, `INE244L07184`, `INE414G07FV4`, `INE528S07128`, `INE882Z08049`, `INE01CY077K8`, `INE05F407DZ1` differ by 15 or 16 days on the 2026-12-24 snapshots); later checks still apply | R-CHECK records each |

Open questions: none. `INE020B07IG5` and `IH3` compute only when the section 28 check corrects the final coupon (the conservative option; without stored terms they stay refused). The price bound is 0.5 to 1.5 times face.
