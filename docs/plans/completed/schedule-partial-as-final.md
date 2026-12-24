# Partial redemption as final

Status: completed 2026-12-24 (D-1b deployed and the version 3 recompute run; D-2 closes the plan). G2 and G3 passed 2026-12-24 (branch `docs/schedule-partial-as-final` from `main` at `b255056`).

Goal: for the yield only, a bond whose kept repayments are all labelled `PARTIAL_REDEMPTION` gets as its final redemption the kept repayment that brings the summary's outstanding face value to zero, within ₹0.01 per kept partial redemption; one shared final-redemption rule feeds every rule that reads it; proven issue-level amounts are scaled to one bond and a redemption total below half the face value is `MISSING_FUTURE_AMOUNTS` ([amount-fixes addendum](schedule-partial-as-final/requirement-amount-fixes.md), G1 2026-12-24); all in calculation version 3 with counts `partialAsFinal`, `scaledAmounts` and `lowRedemptionTotal` on the yield log lines; one recompute by the owner after the deploy. Decision record: [0031](../../decisions/0031-partial-redemption-as-final.md).

- Requirement (authoritative for scope): [requirement.md](schedule-partial-as-final/requirement.md) and [requirement-amount-fixes.md](schedule-partial-as-final/requirement-amount-fixes.md), G1 approved 2026-12-24
- High-level design: [schedule-partial-as-final-hld.md](../../specs/schedule-partial-as-final-hld.md)
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) sections 24.1, 24.2, 24.3 (steps 2, 2a, 3, 5.0, 5.3, 5.5), 24.7, 24.8, 24.9, 24.11, 26.3 and 26.4; test cases U-YLD-27 to U-YLD-34 and I-YLD-14 (U-YLD-02, U-YLD-06, U-YLD-13 and I-YLD-07 extended) in [testing-strategy.md](../../engineering/testing-strategy.md)
- Depends on `yield-price-basis` D-2b2 (on `main`: the review in every write path and frozen thresholds). Only this repository changes.

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-24 |
| G2 | HLD, LLD sections, decision 0031, test IDs, this plan | passed 2026-12-24 |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | passed 2026-12-24 (owner standing approval) |

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys (`deploy.yml`, then `smoke.yml`); each PR is safe to deploy on its own. D-1a and D-1b are two PRs stacked with `gh stack`, because both rules together are likely above the 400-line budget. **`VERSION` 3 lands only in the top PR**: every rule of section 24.3 changes figures, so a bottom PR that wired the promotion would either mislabel records as version 2 or ship version 3 without the amount fixes and need a second recompute. The bottom PR therefore adds only pure, unwired types and deploys with no behaviour change.

1. **D-0 Design documents** (`docs/schedule-partial-as-final`): HLD, LLD edits, decision 0031 and its index line, the status lines of 0021 and 0029, the bond-yield HLD's reason list, test IDs, this plan, [tasks.json](schedule-partial-as-final/tasks.json), the simulated ISIN lists [simulated-isins.md](schedule-partial-as-final/simulated-isins.md) (snapshots of 2026-12-22 and 2026-12-24) and the README entries. No code.
2. **D-1a Rule types** (`feat/schedule-final-redemption-types`): `FinalRedemption` (`of`, `partialConfirmedBy(kept, faceValue, stepOneFinal)`) and `IssueLevelScale` (`of`), and `ResolvedPayments.scaledBy` unused, in `bondyield.domain`, called by nothing yet; `ResolvedPayments.of` and its clusters are unchanged. Tests: U-YLD-27's `FinalRedemptionTest` (tolerance bounds at ±1 paisa, t growing with the kept partials, missing amount, face null or 0, early reach, condition (d)) and U-YLD-32's `IssueLevelScaleTest` and `ResolvedPaymentsTest` `scaledBy` cases. No behaviour change, `VERSION` stays 2; safe to deploy alone. About 190 production lines.
3. **D-1b Calculation version 3** (`feat/schedule-partial-as-final`, on D-1a): `ResolvedPayments` (the step 2 exemption keyed on `FinalRedemption`), `YieldCashFlows` (steps 5.0, 5.3, 5.5) and `AccrualTimeline` (face-value per-day methods) on both types; `PriceBasisDecider` passes the day's face value; `BondYieldCalculator.VERSION` 3 and the three record flags; `YieldCounts` fields, `ContainedCalculation.countsOf` and `RecomputeStoredYields.Batch` summing the three counts; the `YieldInputs` Javadoc corrected (the calculator now reads `couponRate`); `generate_golden.py` extended with the version 3 rules in Python `decimal` (scaling, promotion with condition (d), low total, the step 2a final in `cumulative_at`, the step 2 exemption in `calibrate_icdm.py`'s `resolve`) and the fixtures regenerated (`couponRate` added to every entry; every existing entry byte-identical except the added `couponRate` field (the stored `coupon_rate_value` ÷ 100, which `RealBondsTest` passes to `YieldInputs`) and `INE540P07400` (k 4,939), `INE658F08433` and `INE658F08490` (k 21,429), which now compute with QuantLib and pyxirr oracles on the scaled flows (their coupon rates verified against the stored values by D-1b); bonds with a full redemption that version 2 computed keep identical figures; `RealBondsTest`'s version assertion becomes 3) plus the real bonds of U-YLD-06; two tech-debt entries: per-bond amounts on the bond page (AC-S3) and the moved-later final partial that keeps both coupons (decision 0012, U-YLD-27); `implementation-status.md`. Tests: U-YLD-27's `ResolvedPayments` exemption cases and both moved-partial bond outcomes, U-YLD-28 to U-YLD-31, U-YLD-32 (calculator and decider cases) to U-YLD-34, I-YLD-14; U-YLD-02, U-YLD-06, U-YLD-13 extended. Estimated about 340 production lines. Size rule (orchestrator, 2026-12-24): if D-1b measures above about 430 production lines (`git diff --stat origin/main -- src/main`), it switches without reopening G3 to the documented alternative: D-1b as a refactor at `VERSION` 2 that only adds the face-value parameters of the `AccrualTimeline` per-day methods (unscaled while unwired), the record flags and counts (always false or 0) and the `ResolvedPayments` fields (clusters unchanged), followed by a small activation PR that switches the `ResolvedPayments` exemption to `FinalRedemption`, wires the three rules and sets `VERSION` 3; `tasks.json`, LLD 24.8 ("When": the version 3 recompute follows the activation PR) and HLD section 8 are then updated and R-RECOMPUTE follows the activation PR. Both PRs touch `bondyield/**`, so `load.yml` reruns I-YLD-07 (gates unchanged); record D-1b's result in the progress log. No contract, migration or Terraform change, so no queue condition.
4. **D-2 Close**: after R-RECOMPUTE, write its figures into the progress log, move this plan, its requirement folder (requirements, `tasks.json`, `simulated-isins.md`) to `docs/plans/completed/`, repoint every link to them (HLD, LLD, decision 0031, testing strategy, README, `implementation-status.md`), and update `implementation-status.md`.

Owner steps (agents never run them):

- **R-RECOMPUTE** (once, for all three rules), preconditions: D-1b's Deploy and Smoke are green; the head of `main` is the deployed commit (Deploy's run for that SHA succeeded); no deploy pending and no merge to this repository until the run ends; not between 20:00 and 22:00 IST. Note in the progress log any reprocess or refetch run between the baseline and the run (the 42-bond NSDL refetch finished on 2026-12-24 at about 15:10 IST, after the baseline below, so its bonds may move outcome independently of version 3).
  1. "Before" count: recount the public screener list (each bond's latest `ytm.reason`) just before the run.
  2. Actions, "Recompute yields" on `main` with `after_isin` empty (LLD 24.8).
  3. Record the run's record-level figures, labelled as records: outcome counts, the sums of `partialAsFinal`, `scaledAmounts` and `lowRedemptionTotal` over the batch lines, and the `BASIS_CHANGED` count.
  4. "After" count: recount the public screener list once the screener copy has refreshed (allow up to an hour).
  5. AC-11 and AC-S4 are measured per bond (after against before): `INCONSISTENT_SCHEDULE` falls by roughly 35 (35 to 44) for the promotion, 23 that move to `MISSING_FUTURE_AMOUNTS`, and 27 for the scaling (earlier estimates 22 and 25); no bond moves to `CALCULATION_ERROR`. These figures are the exact-rule simulation ([simulated-isins.md](schedule-partial-as-final/simulated-isins.md); approximate: page snapshots, last trade's face, record dates ignored).
  6. Check every ISIN of the run's `Price basis changed` lines against the promoted and scaled lists of simulated-isins.md and U-YLD-06: any other bond changing basis is unexpected and is reported before D-2 (version 3 changes figures only through those bonds' new building days).

Version 2 baseline (2026-12-24):

| Source | When | Figures |
|---|---|---|
| Recompute run 51549087296 (`main` `b255056`, version 2) | 2026-12-24 14:19 to 14:21 IST | records (1,854 ISINs, 20,221 summaries): `AVAILABLE` 17,761, `INCONSISTENT_SCHEDULE` 1,566, `OUT_OF_RANGE` 434, `NO_CASH_FLOWS` 255, `MISSING_FUTURE_AMOUNTS` 191, `MATURED` 14 |
| Public screener list, per bond | 2026-12-24 14:35 IST | 1,808 bonds: `AVAILABLE` 1,506, `INCONSISTENT_SCHEDULE` 165, `OUT_OF_RANGE` 76, `NO_CASH_FLOWS` 31, `MISSING_FUTURE_AMOUNTS` 27, `MATURED` 3 (may predate the copy refresh after that run; R-RECOMPUTE takes a fresh "before" count) |

Dependent feature: `yield-near-maturity` (calculation version 4) waits for this plan's D-0 (its N-0 merges after it), D-1b on `main` (its N-2 branches from `main` after it) and this R-RECOMPUTE recorded here (its N-2 merges after it). This feature does not wait for it.

## Merge triggers

No `[skip ci]` is used (owner's standing practice): every merge to `main` deploys.

| Workflow | Trigger | Runs for this feature |
|---|---|---|
| `ci.yml` | pull request (opened, synchronize, reopened, edited) and push to `main` | every PR and every merge |
| `load.yml` | pull request touching `bondyield/**`, `screener/**`, migrations or itself | D-1a, D-1b (I-YLD-07) |
| `deploy.yml` | push to `main` | every merge (D-0, D-1a, D-1b, D-2); only D-1b changes behaviour |
| `smoke.yml` | `workflow_run` after Deploy completes on `main` | after every deploy |
| `recompute-yields.yml`, `reprocess-sources.yml`, `destroy-application.yml` | `workflow_dispatch` only (owner) | R-RECOMPUTE only |

## Task DAG

Source: [tasks.json](schedule-partial-as-final/tasks.json), written at G3. Planned layout: D-1b is estimated at about 340 production lines (golden and calibration scripts are test resources), under the 400 budget; the alternative (VERSION 2 refactor plus activation PR) applies only under the size rule of Scope item 3. Stack S1 is D-0, D-1a, D-1b (each merge deploys; only D-1b changes behaviour). S2 is the owner's R-RECOMPUTE then D-2, started from main after D-1b is merged. dag.py warnings: release task (intended, owner step); S2 has no design task (its design is D-0); no 'metrics' task (HLD 6.1: no new metric, YieldComputation{Outcome} already shows the move). The screener copy refresh after the recompute is not part of this feature (screener read path, outside the bondyield scope of requirement.md) and is left for its own change.

```mermaid
flowchart TD
  subgraph S1["S1 · data-processing-service"]
    D-0["D-0: Design documents: HLD, LLD 24/26.3-26.5, decision 0031, test IDs, plan<br/>design · done"]
    D-1a["D-1a: Pure unwired types FinalRedemption and IssueLevelScale, ResolvedPayments.scaledBy (VERSION 2)<br/>code · done"]
    D-1b["D-1b: Calculation version 3: wire promotion, scaling and low-total rules; counts; fixtures<br/>code · done"]
  end
  subgraph S2["S2 · data-processing-service"]
    R-RECOMPUTE["R-RECOMPUTE: Owner: run Recompute yields on main after D-1b Deploy and Smoke (not 20:00-22:00 IST)<br/>release · done"]
    D-2["D-2: Close: record recompute results, move plan and requirement to completed/, status file<br/>docs · in review"]
  end
  D-0 --> D-1a
  D-1a --> D-1b
  D-1b --> R-RECOMPUTE
  R-RECOMPUTE --> D-2
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

```text
wave 1: D-0 (data-processing-service)
wave 2: D-1a (data-processing-service)
wave 3: D-1b (data-processing-service)
wave 4: R-RECOMPUTE (data-processing-service)
wave 5: D-2 (data-processing-service)
```


## PRs

| Task | PR | State |
|---|---|---|
| D-0 | [#173](https://github.com/maverickuser/data-processing-service/pull/173) | merged (d83b7a3) |
| D-1a | [#175](https://github.com/maverickuser/data-processing-service/pull/175) | merged (c3bce23) |
| D-1b | [#177](https://github.com/maverickuser/data-processing-service/pull/177) | merged (9753a34), deployed |
| R-RECOMPUTE | run 51640984492 (no PR) | success |
| D-2 | this change | closes the plan |

## Progress log

- 2026-12-24: G1 approved. Design written (D-0), open questions none.
- 2026-12-24: amount-fixes addendum G1 approved under the owner's standing approval; design extended in the same decision 0031 and version 3; stack D-1a (types) and D-1b (wiring and version).
- 2026-12-24: G2 passed under the owner's standing approval ("be on auto approval for all requirements unless there are specific questions"; "just do it"), after design-critic rounds 1 to 4; the last two edits (C28 U-YLD-27 moved-later final partial asserts today's decision 0012 behaviour, both coupons kept, with a D-1b tech-debt entry; C29 AC-S1 fixture wording) made by the orchestrator exactly as the critic wrote them.
- 2026-12-24: G3 passed under the owner's standing approval ("keep running and auto approve"), after plan-critic rounds 1 and 2; the last required items (C13 tolerance wording, C14 fallback split) applied exactly as the critic wrote them.
- 2026-12-24: D-1b built as one PR (size rule: `git diff --stat a91ae39 -- src/main` is 328 insertions and 98 deletions, 426 lines, below about 430, so no split). Local `make test-load` (I-YLD-07, gates unchanged): 450-bond file median of three warm passes 2,283 ms scaled (gate 4 s), 250-summary recompute 910 ms scaled (gate 1.5 s); `load.yml` reruns it on the PR. Fixtures regenerated with QuantLib 1.44.1 and pyxirr 0.10.8: the 66 existing `real-bonds.json` entries byte-identical apart from `couponRate` except `INE540P07400`, `INE658F08433`, `INE658F08490`; `golden.json` unchanged; 19 read-API bonds added.
- 2026-12-24: D-1a merged (#175, c3bce23). D-1b merged (#177, 9753a34). Its Deploy (run 51631309334) failed at first in the package build step on a Maven Central HTTP 429; the rerun passed, and Smoke (run 51638257390) was green.
- 2026-12-24: R-RECOMPUTE. The owner ran "Recompute yields" (run 51640984492, success, about 23:39 IST) on `main` at 89d772c (D-1b and the screener reload of #179). Record-level figures from the run log, one batch, 1,854 ISINs, 20,221 summaries: `AVAILABLE` 18,293, `INCONSISTENT_SCHEDULE` 699, `MISSING_FUTURE_AMOUNTS` 512, `OUT_OF_RANGE` 448, `NO_CASH_FLOWS` 255, `MATURED` 14, no `CALCULATION_ERROR`.
- 2026-12-24: public screener list counts, 1,808 bonds, just before (23:38 IST) and after (23:44 IST) the run:

  | Shown as | Before | After |
  |---|---|---|
  | Yield shown | 1,521 | 1,582 |
  | Schedule unclear | 165 | 78 |
  | Not yet published | 27 | 49 |
  | Unusual price | 61 | 65 |
  | Not yet from NSDL | 31 | 31 |
  | Matured | 3 | 3 |

- 2026-12-24: not recorded. These are list totals, not the per-bond comparison AC-11 and AC-S4 ask for. The batch-line sums of `partialAsFinal`, `scaledAmounts` and `lowRedemptionTotal`, the `BASIS_CHANGED` count and the check of the `Price basis changed` ISINs against [simulated-isins.md](schedule-partial-as-final/simulated-isins.md) (Scope, R-RECOMPUTE steps 3 and 6) were not collected for this record.
