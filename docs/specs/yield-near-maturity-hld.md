# Too close to maturity — high-level design

Status: approved (G2 passed 2026-12-24) · Requirement: [requirement.md](../plans/active/yield-near-maturity/requirement.md) (G1 approved 2026-12-24) · Plan: [yield-near-maturity.md](../plans/active/yield-near-maturity.md) · Decision: [0032](../decisions/0032-too-close-to-maturity.md) · Web decision: bond-screener-web 0020

This document is authoritative for the cross-repository design of the feature. Each repository's LLD is authoritative for its behaviour: this repository's [LLD](structured-file-processing-lld.md) sections 20.6, 20.7, 22.1, 24.1, 24.5 ("Too close to maturity"), 24.6, 24.7, 24.9, 24.10, 26.4 step 5 and section 27; bond-screener-web's LLD sections 4.2 ("Yield: wording") and 5.

## 1. Problem and goals

Close to redemption, annualising the small gap between price and redemption value turns a small price error into a large yield swing. Those bonds show "Unusual price" (`OUT_OF_RANGE`), which wrongly blames the trade, or an in-range number that is mostly noise (`INE08XP07449`: 33.26% on a 12.5% coupon, 29 days left). Goals:

- A figure (XIRR, street, VWAP) that would be shown or `OUT_OF_RANGE` gets `TOO_CLOSE_TO_MATURITY` when its record settles fewer than 91 days before the final redemption; no value or percent is sent and `ytm.status` is `UNAVAILABLE` (AC-1, AC-3).
- Data reasons, `NOT_CONVERGED` and `CALCULATION_ERROR` keep their place (AC-2); the raw value is stored, never sent (AC-5); the rows sort last (AC-6). Since decision 0036 such a bond is not listed in the screener.
- Price-basis decisions are unchanged for every bond (AC-4).
- Logs count `tooCloseToMaturity`; `YieldComputation{Outcome=TOO_CLOSE_TO_MATURITY}`; no alarm (AC-7).
- Read OpenAPI 1.11.0 carries the value; the site shows "Too close to maturity" with the approved long text, and ships before this service writes the value (AC-8).
- After the deploy and the owner's recompute, no bond settling under 91 days from final redemption shows a value or `OUT_OF_RANGE` (AC-9, about 94 bonds).

## 2. Non-goals

`MATURED` on bonds whose schedule ends weeks before the redemption date (separate). Per-bond price-sensitivity thresholds. Any change to price-basis thresholds, the solver, the range rule or the cash-flow reasons. Showing the day count to the user.

## 3. Context

`BondYieldCalculator.calculate` (LLD 24.1, 24.5) builds a record from `YieldCashFlows` (24.3), solves each figure (24.6) and applies `YieldRange` in its private `solved` step. `ContainedCalculation` wraps it for every write path (bhavcopy, NSDL, reported trades, recompute; 24.7). `PriceBasisDecider` step 5 (26.4) calls `calculate` directly and reads the XIRR's `OUT_OF_RANGE` on `CLEAN` against a shown XIRR on `DIRTY`. The screener reads `security_yields` with its own SQL (20.9, 20.12) and sends a value only without a reason. V15's checks allow a value only with `OUT_OF_RANGE`. The parallel feature schedule-partial-as-final (decision 0031, accepted and on `main` since #173) adds the shared `FinalRedemption` rule (24.3 step 2a) and sets calculation version 3.

## 4. Design

### 4.1 Components and responsibilities

| Repository | Package or module | Component | Change |
|---|---|---|---|
| data-processing-service | `screener.domain` | `YieldReason`, `YieldFigure` | `TOO_CLOSE_TO_MATURITY`; a value allowed with it (N-1) |
| data-processing-service | `publication.domain` | `YieldCounts` | `tooCloseToMaturity` log field (N-1) |
| data-processing-service | `db/migration` | V19 | Widens six `security_yields` checks (N-1) |
| data-processing-service | `docs/specs` | Read OpenAPI 1.11.0 | Enum value, YAML and JSON (N-1) |
| data-processing-service | `bondyield.domain` | `MaturityProximityRule` | New: the 91-day rule over a record (N-2) |
| data-processing-service | `bondyield.domain` | `YieldCashFlows`, `BondYieldRecord` | Expose the kept final redemption date, not stored (N-2) |
| data-processing-service | `bondyield.application` | `ContainedCalculation` | Applies the rule after `calculate` (N-2) |
| data-processing-service | `bondyield.domain` | `BondYieldCalculator.calculate`, `PriceBasisDecider` | Unchanged: the calculation before the rule; `VERSION` 4 (N-2) |
| bond-screener-web | `docs/specs`, `src/api/generated` | OpenAPI copy and generated types | Resync to 1.11.0 (`scripts/sync_dps_openapi.sh`) (W-1) |
| bond-screener-web | `src/domain` | `enums.ts` `YIELD_REASONS`, `yield.ts` `YIELD_REASON_TEXT` | The value and its short and long text (W-1) |

### 4.2 Data flow

```mermaid
flowchart TD
  T[Bhavcopy, NSDL publish, reported trades or owner recompute] --> L[Lock security row, read inputs and summaries]
  L --> D[PriceBasisDecider: steps 1 to 6]
  D -- step 5 --> C0[BondYieldCalculator.calculate on CLEAN and DIRTY: pre-rule XIRR]
  C0 --> D
  D --> CC[ContainedCalculation per summary]
  CC --> C[BondYieldCalculator.calculate: cash flows, FinalRedemption, solve, YieldRange]
  C --> R{MaturityProximityRule: days from settlement S to final redemption F below 91?}
  R -- no --> W[Record as calculated]
  R -- yes --> X[Each shown or OUT_OF_RANGE figure becomes TOO_CLOSE_TO_MATURITY, value kept; other reasons unchanged]
  X --> W
  C -. RuntimeException .-> E[CALCULATION_ERROR record, existing alarm]
  R -. shown figure without F: IllegalStateException .-> E
  W --> U[Upsert security_yields, V19 checks allow the value with the reason]
  U --> G[After commit: log tooCloseToMaturity, YieldComputation Outcome]
  U --> S[Screener copy and details read]
  S --> A[API: value and percent null, status UNAVAILABLE, sorts last; not listed since decision 0036]
  A --> B[bond-screener-web: Too close to maturity, long text in popover and details]
```

The decider and the record writers call the same `calculate`; only `ContainedCalculation`, which every write goes through, applies the rule. So the decision for a bond near maturity is made on exactly the figures it was made on before (AC-4), and every stored figure has passed the rule (AC-1).

### 4.3 Interfaces and contracts

| Interface | Producer | Consumers | Change | Compatibility |
|---|---|---|---|---|
| Read OpenAPI `ScreenerYieldReason` | data-processing-service | bond-screener-web | `TOO_CLOSE_TO_MATURITY`; version 1.11.0 (after the yield-price-basis plan's 1.10.0) | Minor: a new enum value. The site shape-checks `reason` as text, so an older site shows no reason text rather than failing; it ships its text first anyway |
| `security_yields` | data-processing-service | its screener reads | V19 widens checks | Additive (decision 0001); the previous release never writes the value |
| Yield log lines | data-processing-service | operators | `tooCloseToMaturity` field | Additive; no consumer parses them |
| `YieldComputation` metric | data-processing-service | CloudWatch | New `Outcome` value | Bounded by the enum; no alarm reads it |
| Processing contracts, submission OpenAPI, events, Terraform | — | — | None | — |

**AC-8 reading.** "Web ships its text before DPS deploys" is read as: before this service deploys the release that writes the value (N-2). N-1 deploys first and is safe, because it only lets the value be read and stored and nothing writes it until N-2; the site's resync needs N-1's 1.11.0 on `main`, and its text is deployed before N-2 merges.

Safe deploy order across repositories: data-processing-service N-1 (value readable, never written), then bond-screener-web W-1 (resync and text), then data-processing-service N-2 (writes the value), then the owner's recompute.

### 4.4 Data and state

Migration V19 (LLD 27.2): drops V15's three reason-list checks and three value-with-reason checks by their generated names and adds six named ones that also allow `TOO_CLOSE_TO_MATURITY` and a value with it, in one `ALTER TABLE` under `SET LOCAL lock_timeout = '10s'`, in a quiet window. No row rewritten, no new column or table, no retention change. `finalRedemptionDate` on `BondYieldRecord` is in memory only. `calculation_version` 4 on rewritten records (after decision 0031's 3).

## 5. Alternatives considered

- **Apply the rule inside `BondYieldCalculator.solved`.** Every figure would pass it, but `PriceBasisDecider` step 5 calls `calculate` and reads `OUT_OF_RANGE` on `CLEAN`: near maturity it would read `TOO_CLOSE_TO_MATURITY` and stop deciding `DIRTY`, changing decisions (against AC-4). A second calculator entry point "without the rule" would work but puts two behaviours behind one class and a flag-like method pair; a separate rule class applied by `ContainedCalculation` keeps `calculate`, the decider, the validation harness and the golden oracles untouched.
- **Count days from today.** Rejected by AC-3: a record is about its own trade; counting from today would change stored records daily without a new input and break idempotency (LLD 24.7).
- **Hide only out-of-range figures near maturity.** Rejected by the owner at G1: in-range numbers near maturity are noise too (`INE681R08125`: 0.48% on 10.25%).
- **Reuse `OUT_OF_RANGE` with new text.** It would keep blaming the trade for in-range noise and make the site's text depend on a day count it may not compute (no browser arithmetic).
- **A per-bond threshold from price sensitivity (duration).** Out of scope; the 91-day rule follows from the platform's existing 0.25 per ₹100 tolerance and is one rule for all figures.
- **Share version 3 with decision 0031** (one recompute for both). Rejected by the orchestrator on 2026-12-24: it would hold 0031's release behind this feature's chain (D-4, the price-basis web W-1, N-1, W-1). Version 4 costs one more full recompute, which is resumable and runs outside 20:00–22:00 IST.
- **Take 1.10.0 and renumber the price-basis D-4.** Rejected: D-4 and the site's W-1 are designed and approved against 1.10.0.

## 6. Non-functional design

### 6.1 Observability

`tooCloseToMaturity` on `Yields recorded`, `Yields recomputed` and `Yield recompute batch` (LLD 24.9, 27.4; U-YLD-38, U-YLD-13). `YieldComputation{Trigger, Outcome=TOO_CLOSE_TO_MATURITY}` and `{Outcome}` (24.9; I-YLD-15). No ISIN, date, price or yield added to any line. Tracing: not applicable, no new boundary; the job's logging context (`jobId`, `attemptNumber`) carries over. No alarm (AC-7); a rule defect raises the existing `yield-calculation-errors`. Runbook: LLD 27.4 and 24.8 "Afterwards".

### 6.2 Reliability

The rule is pure, deterministic and idempotent (depends on the record's settlement date and stored inputs, LLD 24.7). Contained per summary by `ContainedCalculation` (`CALCULATION_ERROR` on a defect). No retry, timeout or queue added. Migration: one transaction; `lock_timeout` 10 s; a wrong constraint name fails the migration and the deploy without applying anything (I-DB-10). The recompute stays resumable (24.8).

### 6.3 Performance and capacity

One `LocalDate` difference and at most three figure copies per record, no I/O: within I-YLD-07's gates (450-bond file 4 s, 250-summary recompute 1.5 s, median of three warm passes), which `load.yml` runs on N-1 and N-2. The decider does no extra work. V19 scans `security_yields` once under its lock; its production row count is `pending` (one row per stored BSE summary, about 450 a trade day; the owner reads it before N-1 merges). While the lock is waited for or held, only the request that triggers a copy load in its environment (or a details read) waits, up to the 10-second lock wait plus the scan; other requests are unaffected; a failed load answers `503` and drops a copy already older than an hour (LLD 27.2).

### 6.4 Security and data

No new data, table, secret, IAM statement, route or input. The stored raw value is the same class of data `OUT_OF_RANGE` already stores and is never sent. Not applicable: authentication, encryption, retention, because nothing new is stored or exposed.

### 6.5 Compatibility and rollout

Additive OpenAPI minor (1.11.0) and additive migration. Web before DPS's writing release. Calculation version 4, after decision 0031's version 3, with its own recompute (section 8). The recompute is never started between 20:00 and 22:00 IST. Rollback: revert N-2 only, rerun the recompute; never revert N-1 or the site's text while any record holds the value.

## 7. Test strategy

| Acceptance criterion or failure mode | Unit | Integration | Other |
|---|---|---|---|
| AC-1 three figures, no value sent | U-YLD-35, U-YLD-36, U-SCR-42 | I-YLD-15, I-READ-14 | — |
| AC-2 reason priority | U-YLD-36 | — | — |
| AC-3 settlement date, final redemption, 90/91/92 | U-YLD-35, U-YLD-37 | I-YLD-15 | — |
| AC-4 price basis unchanged | U-YLD-39 | I-YLD-15 (`security_price_bases` identical) | — |
| AC-5 raw value stored | U-YLD-36 | I-YLD-15, I-DB-10 | — |
| AC-6 sorts last | U-SCR-42 | I-SCR-22 | — |
| AC-7 log count and metric | U-YLD-38, U-YLD-13 | I-YLD-15 | — |
| AC-8 OpenAPI and site text | — | I-READ-14; web I-WEB-28 | `make check-contracts` both repositories; web U-WEB-49, C-WEB-01, C-WEB-02 |
| AC-9 production | — | — | owner's recompute answer and a live details read, recorded in the plan |
| Migration lock and names | — | I-DB-10 | — |
| Rule defect contained | U-YLD-36, U-YLD-38 | — | — |
| Performance | — | I-YLD-07 (`load.yml`) | — |

New IDs: this repository U-YLD-35 to U-YLD-39, U-ARCH-05, U-SCR-42, I-YLD-15, I-DB-10, I-READ-14, I-SCR-22 ([testing strategy](../engineering/testing-strategy.md)); bond-screener-web U-WEB-49 and I-WEB-28.

## 8. Rollout and merge order

Every merge to `main` in either repository deploys to production (`deploy.yml`; then `smoke.yml` here, S-WEB-01 in the site's deploy).

1. **DPS N-0** design (`docs/yield-near-maturity`), after schedule-partial-as-final's D-0 is on `main` (this design names its `FinalRedemption`). Deploy changes nothing. **Web W-0** design, any time after.
2. **DPS N-1** reason value: `YieldReason`, `YieldFigure`, `YieldCounts`, V19, read OpenAPI 1.11.0. After the yield-price-basis plan's D-4 (1.10.0). Merge condition: the V19 quiet window (LLD 27.2). Triggers `ci.yml`, `load.yml` on the PR; the merge deploys (Flyway applies V19 in the migration function) and runs smoke. Nothing writes the value yet.
3. **Web W-1** resync to 1.11.0 and the text, after N-1 is on `main` and after the yield-price-basis plan's web W-1 (1.10.0) has merged. `make check-contracts DPS_DIR=<checkout>` as PR evidence. The merge deploys the site.
4. **DPS N-2** the rule and `VERSION` 4, branched from `main` after schedule-partial-as-final's D-1b (`VERSION` 3) has merged, not stacked on it; merge only once W-1 is deployed and schedule-partial-as-final's R-RECOMPUTE (version 3) is recorded, so the two recomputes never overlap or interleave, not between 20:00 and 22:00 IST. Triggers `ci.yml`, `load.yml`; the merge deploys and runs smoke. **Merge holds for N-2** (all must hold): N-1's Deploy and Smoke succeeded; the site's W-1 Deploy and S-WEB-01 succeeded; schedule-partial-as-final's D-2 merged with its version 3 recompute recorded; no Deploy or recompute run in progress; not between 20:00 and 22:00 IST.
5. **R-RECOMPUTE** (owner, version 4, this feature's own; schedule-partial-as-final runs its version 3 recompute separately, earlier): after N-2's Deploy and Smoke are green, Actions, "Recompute yields" on `main`, not between 20:00 and 22:00 IST, no deploy pending. Record the answer's `TOO_CLOSE_TO_MATURITY` count as a record count (every BSE summary), then, at least 60 minutes after the last batch (so every read environment has reloaded), check AC-9 per bond on each bond's latest BSE summary through the public details and list reads (plan, R-CHECK; about 94 bonds).
6. **W-2, then N-3 last**: close-outs (results recorded, PR table filled, plans moved to `completed/` with links repointed, status files).

**Release dependency.** One way only: N-2 needs schedule-partial-as-final's D-1b on `main` (`FinalRedemption` wired, `VERSION` 3). Decision 0031's release and recompute do not wait for this feature. N-0 merges after that feature's D-0, whose `FinalRedemption` this design names.

No feature flag: the calculation version is the switch. Rollback: revert N-2, which returns to version 3, and rerun the recompute; W-1 and N-1 stay. There is no fallback path: schedule-partial-as-final's D-1b lands long before N-2 can, since N-2 already waits on D-4 and the site's resyncs.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| The decider starts reading the post-rule figure in a later change and changes decisions | The rule lives outside `calculate`; U-YLD-39 asserts identical decisions over all fixtures and short-dated bonds |
| A new write path calls `BondYieldCalculator.calculate` directly and stores figures without the rule | U-ARCH-05: only `ContainedCalculation`, `PriceBasisDecider` and `BondYieldCalculator` itself may call it |
| V19's generated constraint names differ in production | Names read from a V17 schema built by the same migrations; no `IF EXISTS`, so a mismatch fails the deploy and applies nothing (I-DB-10) |
| V19 waits on the lock during a job | `lock_timeout` 10 s and the owner's quiet window; a timeout fails and is rerun |
| Records between N-2's deploy and the recompute mix rules | The recompute follows Smoke; the read API sends `calculationVersion` |
| Two full recomputes close together (version 3, then 4) | Each is resumable and idempotent, runs outside 20:00–22:00 IST; version 4 changes only near-maturity figures |
| Text conflicts with the parallel LLD edits (24.1, 24.7, 24.9) | Done: N-0 was rebased on schedule-partial-as-final's D-0 (#173) before merging |
| A bond near redemption with a correct price loses a meaningful yield | Accepted by the owner at G1; the 91-day threshold is the 1-point swing of the same-price tolerance |
| `OUT_OF_RANGE` audit information is overwritten near maturity | The raw value is kept; the range can be recomputed from it offline |

Open questions: none.
