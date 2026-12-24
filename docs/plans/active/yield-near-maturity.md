# Too close to maturity

Status: design written 2026-12-24; G2 passed 2026-12-24 (branch `docs/yield-near-maturity` rebased on `main` at `d83b7a3`, after decision 0031's D-0, #173); G3 passed 2026-12-24; N-0 is PR #174.

Goal: a yield figure whose record settles fewer than 91 calendar days before the bond's final redemption shows the reason `TOO_CLOSE_TO_MATURITY` ("Too close to maturity") instead of a noisy number or "Unusual price", for all three figures, without changing any price-basis decision; calculation version 4, released after schedule-partial-as-final's version 3 with its own recompute.

- Requirement (authoritative for scope): [requirement.md](yield-near-maturity/requirement.md), G1 approved 2026-12-24
- High-level design (authoritative across repositories): [yield-near-maturity-hld.md](../../specs/yield-near-maturity-hld.md)
- Decision: [0032](../../decisions/0032-too-close-to-maturity.md)
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) section 27, and sections 20.6, 20.7, 22.1, 24.1, 24.5, 24.6, 24.7, 24.9, 24.10, 24.11 and 26.4 step 5; test cases U-YLD-35 to U-YLD-39, U-SCR-42, I-YLD-15, I-DB-10, I-READ-14, I-SCR-22 (U-YLD-13, U-YLD-14 extended) in [testing-strategy.md](../../engineering/testing-strategy.md)
- Webapp plan: <https://github.com/maverickuser/bond-screener-web/blob/main/docs/plans/active/yield-near-maturity.md> (decision 0020)
- Depends on: schedule-partial-as-final D-0 (its `FinalRedemption`, decision 0031; N-0 merges after it) and D-1b on `main` (version 3; N-2 branches from `main` after it, not stacked); that feature does not wait for this one; yield-price-basis D-4 (read OpenAPI 1.10.0) before N-1, and that plan's web W-1 (1.10.0) before this feature's web W-1.

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-24 |
| G2 | HLD, LLD sections, decision 0032 (and web 0020), test IDs, plans | passed 2026-12-24 |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval, except the owner stops named under Merge triggers) | passed 2026-12-24 under the owner's standing approval |

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys (`deploy.yml`, then `smoke.yml`); each PR is safe to deploy on its own.

1. **N-0 Design documents** (`docs/yield-near-maturity`): HLD, LLD edits and section 27, decision 0032 and its index line, test IDs, this plan, README entries. Rebased onto schedule-partial-as-final's D-0 before merging; on that rebase the version text is rewritten in place, not appended: the LLD 24.1 `BondYieldCalculator` row reads `VERSION` 4, and 24.7's calculation-version line reads "4 since decision 0032; 3 since decision 0031; 2 since decision 0029; 1 before" (26.5's row likewise). No code. The log-field order it documents (LLD 24.9) is the outcome counts with `tooCloseToMaturity` after `calculationError`, then the price-basis decision fields.
2. **N-1 Reason value** (`feat/yield-near-maturity-reason`, after yield-price-basis D-4): `YieldReason.TOO_CLOSE_TO_MATURITY`, `YieldFigure` invariant and `tooCloseToMaturity`, `YieldCounts.LOGGED`, migration V19, read OpenAPI 1.11.0 (YAML and JSON twin). Nothing writes the value. U-SCR-42 (with the YieldFigure invariant), U-YLD-13 (the tooCloseToMaturity log field) and U-YLD-14 extended, I-DB-10, I-READ-14, I-SCR-22; `docs/plans/implementation-status.md` updated. **Merge condition** (owner confirms): no NSDL, BSE or reported-trades job queued or processing, not between 20:00 IST and that day's bhavcopy processing, and no `recompute-yields` or `reprocess-sources` run.
3. **N-2 The rule and version 4** (`feat/too-close-to-maturity`, branched from `main` after schedule-partial-as-final's D-1b has merged; merge only after web W-1 is deployed and after schedule-partial-as-final's R-RECOMPUTE (version 3) is recorded in its plan, not between 20:00 and 22:00 IST): `MaturityProximityRule`, `YieldCashFlows.finalRedemptionDate()`, `BondYieldRecord.finalRedemptionDate`, `ContainedCalculation`, `BondYieldCalculator.VERSION` 4, the constant `MaturityProximityRule.MINIMUM_DAYS` (91, LLD 24.10), golden and real-bond fixtures' `calculationVersion`, real-bond fixtures `INE08XP07449` and `INE681R08125`. U-YLD-35 to U-YLD-39, U-ARCH-05, I-YLD-15; `docs/plans/implementation-status.md` updated. Rollback: revert N-2, which returns to version 3, and rerun the recompute. **Merge holds for N-2** (all must hold): N-1's Deploy and Smoke succeeded; the site's W-1 Deploy and S-WEB-01 succeeded; schedule-partial-as-final's D-2 merged with its version 3 recompute recorded; no Deploy or recompute run in progress; not between 20:00 and 22:00 IST.
4. **N-3 Close** (last task, after R-CHECK and the web's W-2): as the bond-yield plan closed, record the outcome in this plan's progress log (R-RECOMPUTE's counts and R-CHECK's per-bond results), fill the PR table with each PR and its merge commit, move this plan and its requirement to `docs/plans/completed/` and repoint every link to them (READMEs, HLD, decision 0032, LLD 27), update `implementation-status.md`.

Owner steps and owner-confirmed checks (agents never run the owner steps):

- **R-RECOMPUTE** (version 4, this feature's own; schedule-partial-as-final's version 3 recompute is separate and earlier): after N-2's Deploy and Smoke are green and no deploy is pending, Actions, "Recompute yields" on `main` with `after_isin` empty (last batch done=true; a details sample shows calculationVersion 4) (LLD 24.8), not between 20:00 and 22:00 IST. Record the answer's `TOO_CLOSE_TO_MATURITY` count, labelled as a **record** count (the answer counts every BSE summary's record, not bonds, so it is not comparable with the 94 bonds), that every record is version 4, and that `CALCULATION_ERROR` did not rise.
- **R-CHECK** (AC-9, per bond, after R-RECOMPUTE; its public reads are run by the orchestrator at least 60 minutes after the recompute's last batch, so every read environment has reloaded its copy, and the owner confirms the results): for each bond of the 2026-12-24 analysis (about 94: 25 `OUT_OF_RANGE`, 69 shown) and every other bond found by listing the screener rows whose `timeToMaturity` is under four months (then checking each one's details, since a row's `timeToMaturity` counts from today, not from its latest settlement), the record of its **latest BSE summary** (the one the screener shows) is checked through the public reads: `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` answers `yieldToMaturity.reason` `TOO_CLOSE_TO_MATURITY` with no value when that summary settles fewer than 91 days before the final redemption, and the bond's list row (`sort=ytm`) sorts last; a bond whose latest settlement is 91 days or more away, or whose latest summary moved since the analysis, is recorded as such. Record the bond count, the exceptions, and that the site shows "Too close to maturity" for `INE08XP07449`.

**Migration note.** The requirement's "as V17" means V17's lock handling (`lock_timeout`, quiet window); the new migration is V19, because V17 is on `main` and screener-refresh, which merges before this task, takes V18. N-1 must not merge before that V18: Flyway refuses a lower version added after a higher one is applied.

## Merge triggers and procedure

| Workflow | Repository | Runs on | Agents may run it |
|---|---|---|---|
| `deploy.yml`, then `smoke.yml` | data-processing-service | every merge to `main` | no (it starts on merge; a rerun is the owner's) |
| `deploy.yml` with S-WEB-01 | bond-screener-web | every merge to `main` | no |
| `recompute-yields.yml` | data-processing-service | the owner, by hand | never |

What each merge deploys: N-0, W-0, W-2 and N-3 are documents only, but they still run a full deploy (no `[skip ci]`). N-1 deploys migration V19 and read OpenAPI 1.11.0, and nothing writes the value yet. W-1 deploys the site's text. N-2 deploys calculation version 4, and new bhavcopy records get the reason from then on.

Procedure:

- Merge one PR at a time. Wait for its Deploy and Smoke (DPS) or Deploy and S-WEB-01 (web) to succeed before the next merge in either repository.
- Before each DPS merge, check that no Deploy is running or pending. Merge nothing to DPS `main` while any recompute runs (schedule-partial-as-final's version 3 or this feature's R-RECOMPUTE).
- Named owner stops: N-1 (the owner confirms the quiet window and reads the V19 row count) and R-RECOMPUTE (the owner runs it). R-CHECK's public reads are run by the orchestrator at least 60 minutes after the last batch, and the results go to the owner.
- N-2 merges only after N-1's Deploy and Smoke succeeded on its merge commit, W-1's Deploy and S-WEB-01 succeeded, and schedule-partial-as-final D-2 merged with its recompute recorded. Not between 20:00 and 22:00 IST.
- A failed deploy (for example V19 failing on `lock_timeout`, SQLSTATE 55P03): stop. The owner reruns Deploy in a quiet window. Nothing else merges until it is green. Agents never rerun `deploy.yml`.
- Order at the end: R-CHECK, then W-2, then N-3 last.

## Task DAG

Source: [tasks.json](yield-near-maturity/tasks.json), validated with `dag.py validate` (0 errors; the warnings are the two owner release tasks and single-task stacks, deliberate because each PR branches from `main`). Blocked on external preconditions (each task's `blocked_reason`): N-1 on read OpenAPI 1.10.0 (yield-price-basis D-4); W-1 on the web resync to 1.10.0; N-2 on the PR that sets VERSION 3. W-1 deployed is a merge hold on N-2, not a graph edge.

```mermaid
flowchart TD
  subgraph S-DPS-DESIGN["S-DPS-DESIGN · data-processing-service"]
    N-0["N-0: Design documents: HLD, LLD section 27 and edits, decision 0032, test IDs, plan<br/>design · blocked"]
  end
  subgraph S-DPS-REASON["S-DPS-REASON · data-processing-service"]
    N-1["N-1: Reason value TOO_CLOSE_TO_MATURITY, YieldCounts.tooCloseToMaturity, migration V19, read OpenAPI 1.11.0 (nothing writes it)<br/>contract · blocked"]
  end
  subgraph S-DPS-RULE["S-DPS-RULE · data-processing-service"]
    N-2["N-2: MaturityProximityRule, ContainedCalculation, finalRedemptionDate, calculation version 4<br/>code · blocked"]
  end
  subgraph S-R-RECOMPUTE["S-R-RECOMPUTE · data-processing-service"]
    R-RECOMPUTE["R-RECOMPUTE: Owner: Recompute yields on main to version 4<br/>release · planned"]
  end
  subgraph S-R-CHECK["S-R-CHECK · data-processing-service"]
    R-CHECK["R-CHECK: Owner: per-bond production check of AC-9<br/>release · planned"]
  end
  subgraph S-DPS-CLOSE["S-DPS-CLOSE · data-processing-service"]
    N-3["N-3: Close: move plan and requirement to completed, update status file<br/>docs · planned"]
  end
  subgraph S-WEB-DESIGN["S-WEB-DESIGN · bond-screener-web"]
    W-0["W-0: Web design documents: LLD 4.2 and 5, decision 0020, test IDs, plan<br/>design · planned"]
  end
  subgraph S-WEB["S-WEB · bond-screener-web"]
    W-1["W-1: Resync read OpenAPI 1.11.0 and add 'Too close to maturity' text<br/>contract · blocked"]
  end
  subgraph S-WEB-CLOSE["S-WEB-CLOSE · bond-screener-web"]
    W-2["W-2: Web close: move plan to completed, update status file<br/>docs · planned"]
  end
  N-0 --> N-1
  N-1 --> N-2
  N-2 --> R-RECOMPUTE
  R-RECOMPUTE --> R-CHECK
  R-CHECK --> N-3
  W-2 --> N-3
  N-0 --> W-0
  W-0 --> W-1
  N-1 --> W-1
  W-1 --> W-2
  R-CHECK --> W-2
  class N-1,N-2,W-1 blocked
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

```text
wave 1: N-0 (data-processing-service)
wave 2: N-1 (data-processing-service), W-0 (bond-screener-web)
wave 3: N-2 (data-processing-service), W-1 (bond-screener-web)
wave 4: R-RECOMPUTE (data-processing-service)
wave 5: R-CHECK (data-processing-service)
wave 6: W-2 (bond-screener-web)
wave 7: N-3 (data-processing-service)
```

## PRs

| Task | PR | State |
|---|---|---|

## Progress log

- 2026-12-24: G1 approved. Design written (N-0), owner open questions none. Orchestrator decision the same day: no coupling to schedule-partial-as-final's release; this feature is calculation version 4 with its own recompute.
- 2026-12-24: design critic rounds 1 and 2 addressed (C1 to C19); orchestrator decisions: version 4 with its own recompute, no fallback (N-2 always after D-1b).
- 2026-12-24: plan review rounds 1 and 2 addressed; orchestrator decisions Q1 (a), Q2 (a), Q3 (a) and C8.
- 2026-12-24: G3 passed 2026-12-24 under the owner's standing approval.

- 2026-12-24: N-1 merge holds. The owner approved merging in a session on 2026-12-24, taking that time as the quiet window and about 20,000 `security_yields` rows as acceptable. The figure is the daily-yield count an earlier recompute reported (20,221), not a direct row count; the job queue was not checked.
