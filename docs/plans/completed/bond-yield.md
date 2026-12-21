# Bond yield (YTM)

Status: completed 2026-12-22. D-0 to D-4b are merged in this repository, and each merge deployed to production; the owner's first production recompute ran on 2026-12-22; this plan's D-5 (the close) moves it into `completed/`. The webapp's W-0 to W-2a are merged, and its W-2b (bond-screener-web #55) closes the web plan in that repository.

Goal: data-processing-service stores a yield to maturity (XIRR headline, ISMA street yield, VWAP yield, or a reason) for every BSE daily summary when it is published, recomputes it when NSDL's inputs change, and sends it on the screener's list (sortable) and bond details; bond-screener-web renders it. Decision records: [0020](../../decisions/0020-store-bond-yields-at-publication.md) and [0021](../../decisions/0021-bond-yield-method.md).

- Requirement (authoritative for scope): [requirement.md](bond-yield/requirement.md)
- High-level design (authoritative across repositories): [bond-yield-hld.md](../../specs/bond-yield-hld.md), on GitHub at <https://github.com/maverickuser/data-processing-service/blob/main/docs/specs/bond-yield-hld.md>
- This service's design: [LLD section 24](../../specs/structured-file-processing-lld.md#24-bond-yield) and sections 8.1, 13.7, the section 20 route table, 20.6, 20.7, 20.9 to 20.12, 22.1, 23.1, 23.5, 23.8; test cases U-YLD-01 to U-YLD-15, I-YLD-01 to I-YLD-08, I-ADM-07d, U-SCR-29 to U-SCR-31 and I-SCR-19 in [testing-strategy.md](../../engineering/testing-strategy.md)
- Webapp plan: <https://github.com/maverickuser/bond-screener-web/blob/main/docs/plans/completed/bond-yield.md>

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-20 |
| G2 | HLD, LLD sections, decision records, test IDs, wording, plan (the HLD's open questions were answered by the owner on 2026-12-20, and the settlement calibration is in decision 0021) | approved 2026-12-21 |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | approved 2026-12-21 |

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys; each PR is safe to deploy on its own.

1. **D-0 Design documents** (`docs/bond-yield`): HLD, LLD, decisions 0020 and 0021, test IDs, tech debt, this plan.
2. **D-1 Domain** (`bondyield.domain`, `InterestSchedule.of`, `StoredCashFlow` record dates, public `CashFlowScheduler.latestPerEvent`, `YieldReason`): solver, cash flows, accrual, figures, golden fixtures and their script. Unused by any path. U-YLD-01 to U-YLD-08, U-YLD-14, U-YLD-15; U-SCR-14 and U-SCR-18 extended. Split into D-1a (numerics, solver), D-1b (cash flows, accrual), D-1c (street yield) and D-1d (calculator, record) for the 400-line limit.
3. **D-2 Write path** (D-2a, D-2b, D-2c): D-2a V15 (table, grants, the `processing_yield_recompute` role) with the ports and JDBC adapters; D-2b `ContainedCalculation`, `RecordBondYields`, `RecomputeBondYields.recomputeFor`, the two publication ports, not yet called; D-2c the calls inside both publication transactions, the metric, logs, the `yield-calculation-errors` alarm and `load.yml` path filter. U-YLD-09, U-YLD-10, U-YLD-13; I-YLD-01 to I-YLD-05, I-YLD-07, I-YLD-08; I-DB-01 and I-OPS-05 extended. From D-2c's deploy, new publications store yields.
4. **D-3 Recompute** (D-3a, D-3b): D-3a `RecomputeBondYields.recomputeAll`, `RecomputeStoredYields`, `YieldRecomputeHandler`, the lambda package check; D-3b the `yield-recompute` function in `infra/application`, `recompute-yields.yml`, `scripts/recompute_yields.sh`, AGENTS.md's workflow and script lists. U-YLD-11, U-YLD-12, I-YLD-06, I-ADM-07d, I-OPS-05.
5. **D-RUN (owner)**: Actions → "Recompute yields" → Run workflow on `main`, after D-3's deploy. Not an agent step.
6. **D-4 Read side** (second stack, after D-2a): D-4a internal plumbing (statement 1 LEFT JOIN, details fourth statement, records, comparator and position; nothing exposed); D-4b parser, both mappings and the whole read OpenAPI 1.8.0 with the guards replaced. U-SCR-29 to U-SCR-31, I-SCR-19; U-SCR-07, I-SCR-15a, I-SCR-16, I-READ-06 extended. May merge before D-RUN.
7. **D-GATE (manual)**: D-4 deployed and smoke green, D-RUN finished (`done: true`), a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` answers with `yieldToMaturity`, and the owner has seen `YieldComputationDuration` from any real run (recompute, NSDL trigger, or a bhavcopy if one arrives) within budget and no `yield-calculation-errors` alarm since D-2. Then the webapp's W-1 may merge.
8. **D-5 Close**: this plan moves to `docs/plans/completed/` (this PR, with the status file and tech debt). The web plan closes in bond-screener-web with W-2b.

## PRs

| Task | Branch | PR | State |
|---|---|---|---|
| D-0 | `docs/bond-yield` | [data-processing-service #132](https://github.com/maverickuser/data-processing-service/pull/132) | merged (05e99a4) |
| D-1a | `feat/bond-yield-numerics` | [data-processing-service #133](https://github.com/maverickuser/data-processing-service/pull/133) | merged (b2330f7) |
| D-1b | `feat/bond-yield-cashflows` | [data-processing-service #134](https://github.com/maverickuser/data-processing-service/pull/134) | merged (aa136f6) |
| D-1c | `feat/bond-yield-street` | [data-processing-service #135](https://github.com/maverickuser/data-processing-service/pull/135) | merged (b96b0df) |
| D-1d | `feat/bond-yield-calculator` | [data-processing-service #136](https://github.com/maverickuser/data-processing-service/pull/136) | merged (6e5d447) |
| D-2a | `feat/bond-yield-storage` | [data-processing-service #137](https://github.com/maverickuser/data-processing-service/pull/137) | merged (9ff329a) |
| D-2b | `feat/bond-yield-application` | [data-processing-service #138](https://github.com/maverickuser/data-processing-service/pull/138) | merged (8da6b20) |
| D-2c | `feat/bond-yield-write-path` | [data-processing-service #139](https://github.com/maverickuser/data-processing-service/pull/139) | merged (29f9f60) |
| D-3a | `feat/bond-yield-recompute` | [data-processing-service #140](https://github.com/maverickuser/data-processing-service/pull/140) | merged (777ffa7) |
| D-4a | `feat/bond-yield-read-plumbing` | [data-processing-service #141](https://github.com/maverickuser/data-processing-service/pull/141) | merged (eceea6b) |
| D-3b | `feat/bond-yield-recompute-function` | [data-processing-service #142](https://github.com/maverickuser/data-processing-service/pull/142) | merged (dcf2a24) |
| D-4b | `feat/bond-yield-read-api` | [data-processing-service #143](https://github.com/maverickuser/data-processing-service/pull/143) | merged (cf7f892) |
| R-RUN | — | no PR | done 2026-12-22: the owner's first production recompute, one batch (outcomes in tech debt) |
| W-0 | `docs/bond-yield (bond-screener-web)` | [bond-screener-web #52](https://github.com/maverickuser/bond-screener-web/pull/52) | merged (ed52c6f) |
| W-1 | `feat/bond-yield-resync` | [bond-screener-web #53](https://github.com/maverickuser/bond-screener-web/pull/53) | merged (b1c5148) |
| W-2a | `feat/bond-yield-render` | [bond-screener-web #54](https://github.com/maverickuser/bond-screener-web/pull/54) | merged (f5eb9be) |
| W-2b | `feat/bond-yield-web-list` | [bond-screener-web #55](https://github.com/maverickuser/bond-screener-web/pull/55) | in review; it closes the web plan |
| D-5 | `docs/bond-yield-close` | this PR | in review |

## Task DAG

Generated from [bond-yield/tasks.json](bond-yield/tasks.json) (G3 approved 2026-12-21).

```mermaid
flowchart TD
  subgraph S-DPS["S-DPS · data-processing-service"]
    D-0["D-0: Design documents: HLD, LLD section 24, decisions 0020 and 0021, test IDs, plans<br/>design · planned"]
    D-1a["D-1a: bondyield numerics: YieldReason, DecimalMath, solver, XIRR present value, range rule, settlement date, golden-value generator; AGENTS.md map gains bondyield/<br/>code · planned"]
    D-1b["D-1b: Cash flows and accrual: StoredCashFlow record date, public latestPerEvent, InterestSchedule.of, YieldInputs/Prices, YieldCashFlows, AccruedInterest<br/>code · planned"]
    D-1c["D-1c: Street yield: StreetPeriods (ISMA periods), StreetPresentValue; street-yield parts of the solver tests<br/>code · planned"]
    D-1d["D-1d: YieldFigure, BondYieldRecord (constructor enforces the V15 invariants), BondYieldCalculator, real-bond and golden fixtures<br/>code · planned"]
    D-2a["D-2a: V15 security_yields and role processing_yield_recompute, BondYieldInputs/BondYieldStore ports and JDBC adapters<br/>code · planned"]
    D-2b["D-2b: Application layer, not yet called: publication ports, YieldCounts, ContainedCalculation, RecordBondYields, RecomputeBondYields.recomputeFor, BondYieldConfiguration<br/>code · planned"]
    D-2c["D-2c: Activate the write path: call the ports inside both publication transactions, YieldComputation metrics, Yields recorded/recomputed logs, yield-calculation-errors alarm, load path filter, Makefile test-load report check, AGENTS.md text for I-YLD-07<br/>code · planned"]
    D-3a["D-3a: Recompute use case and entry point: RecomputeBondYields.recomputeAll, RecomputeStoredYields, YieldRecomputeHandler, batch logs and recompute metric, check_lambda_package.sh handler list, AGENTS.md lambda/ map line<br/>code · planned"]
    D-3b["D-3b: yield-recompute function (no trigger), IAM as processing_yield_recompute, recompute-yields.yml, scripts/recompute_yields.sh, AGENTS.md workflow and script lists, runbook<br/>infra · planned"]
  end
  subgraph S-READ["S-READ · data-processing-service"]
    D-4a["D-4a: Read plumbing, not exposed: copy statement 1 LEFT JOIN on security_yields, details fourth statement, row and BondYield records, comparator, page position and group sort value for ytm (parser still refuses sort=ytm; U-SCR-07 keeps yield banned)<br/>code · planned"]
    D-4b["D-4b: Expose: parser accepts sort=ytm, ytm on rows and yieldToMaturity on details, the whole read OpenAPI 1.8.0 (YAML and JSON twin), U-SCR-07 details check exempts only yieldtomaturity<br/>code · planned"]
  end
  subgraph S-WEB["S-WEB · bond-screener-web"]
    W-0["W-0: Design documents: LLD edits, decision 0017, test IDs, plan<br/>design · planned"]
    W-1["W-1: Resync to read OpenAPI 1.8.0: sync script, regenerated types, fixtures with ytm and yieldToMaturity, view types; delete the no-yield-labels guard and its AGENTS.md map line (the generated types now contain the word)<br/>contract · planned"]
    W-2a["W-2a: Render yield: domain/yield.ts (texts, compounding labels), YTM key figure with price date, details rows, ytm info topic and glossary term<br/>code · planned"]
    W-2b["W-2b: YTM list column, sort=ytm header and URL codec, card label; closes the web plan (move to completed, status file)<br/>code · planned"]
  end
  subgraph S-RUN["S-RUN · data-processing-service"]
    R-RUN["R-RUN: OWNER: run Actions, Recompute yields, on main until done (agents never run it)<br/>release · planned"]
  end
  subgraph S-ALERT["S-ALERT · data-processing-service"]
    R-ALERT["R-ALERT: OWNER REMINDER (non-blocking): set production alert_email (takes effect at the next deploy) and confirm the SNS subscription so yield-calculation-errors reaches someone<br/>release · planned"]
  end
  subgraph S-GATE["S-GATE · data-processing-service"]
    R-GATE["R-GATE: OWNER GATE: D-4b deployed and smoke green, R-RUN done (done:true), live details shows yieldToMaturity, YieldComputationDuration from any real run (recompute, NSDL trigger, or bhavcopy if one arrives) within budget, no yield-calculation-errors alarm<br/>release · planned"]
  end
  subgraph S-CLOSE["S-CLOSE · data-processing-service"]
    D-5["D-5: Close the plan: move docs/plans/active/bond-yield to completed, update the status file and tech debt<br/>docs · planned"]
  end
  D-0 --> D-1a
  D-1a --> D-1b
  D-1b --> D-1c
  D-1c --> D-1d
  D-1d --> D-2a
  D-2a --> D-2b
  D-2b --> D-2c
  D-2c --> D-3a
  D-3a --> D-3b
  D-0 --> D-4a
  D-1a --> D-4a
  D-2a --> D-4a
  D-4a --> D-4b
  D-3b --> R-RUN
  D-2c --> R-ALERT
  D-4b --> R-GATE
  R-RUN --> R-GATE
  W-0 --> W-1
  R-GATE --> W-1
  W-1 --> W-2a
  W-2a --> W-2b
  W-2b --> D-5
  D-4b --> D-5
  R-GATE --> D-5
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

Waves:

```text
wave 1: D-0 (data-processing-service), W-0 (bond-screener-web)
wave 2: D-1a (data-processing-service)
wave 3: D-1b (data-processing-service)
wave 4: D-1c (data-processing-service)
wave 5: D-1d (data-processing-service)
wave 6: D-2a (data-processing-service)
wave 7: D-2b (data-processing-service), D-4a (data-processing-service)
wave 8: D-2c (data-processing-service), D-4b (data-processing-service)
wave 9: D-3a (data-processing-service), R-ALERT (data-processing-service)
wave 10: D-3b (data-processing-service)
wave 11: R-RUN (data-processing-service)
wave 12: R-GATE (data-processing-service)
wave 13: W-1 (bond-screener-web)
wave 14: W-2a (bond-screener-web)
wave 15: W-2b (bond-screener-web)
wave 16: D-5 (data-processing-service)
```

D-4a is wave 7 on paper (dag.py cannot express the pre-merge hold on D-2a); it starts after D-2a has merged and deployed, in practice about waves 9-10.

### Stacks (data-processing-service)

- **S-DPS** (write path): D-0, D-1a, D-1b, D-1c, D-1d, D-2a, D-2b, D-2c, D-3a, D-3b. D-1c holds the street yield (StreetPeriods, StreetPresentValue); D-1d the calculator and record. D-2a's merge is held until D-2c's integration tests and D-3a's I-YLD-06 are green on their stacked branches (V15 is frozen once merged).
- **S-READ** (read side): D-4a (internal read plumbing, nothing exposed, `sort=ytm` still refused, "yield" still banned in U-SCR-07) and D-4b (parser accepts `ytm`, both response mappings, the whole read OpenAPI 1.8.0 as YAML and JSON twin, U-SCR-07 details exemption of only `yieldtomaturity`, U-SCR-31, I-SCR-19, I-READ-06). It needs only D-1a (`YieldReason`) and D-2a (`security_yields`), so it may merge any time after D-2a; nothing consumes it and the fields show `NOT_YET_COMPUTED` until the recompute run.
- **S-CLOSE** (D-5) stays outside both stacks: it waits for the webapp's last PR (W-2b), and inside a stack it would hold the merge of D-4b's layers.
- **S-RUN, S-ALERT, S-GATE**: one owner task each, no branch and no PR (the branch field is unused).

Size rule: no PR may merge over about 400 production lines. Fallback split points if an estimate proves low: D-1a at DecimalMath versus the solver; D-1b at YieldCashFlows versus inputs and accrual; D-2a at V15 versus the adapters; D-2b at ContainedCalculation versus the recorders.

### Owner tasks (release type)

Agents never perform these; the orchestrator marks one `merged` only on the owner's confirmation with evidence.

| Task | What | Evidence |
|---|---|---|
| R-ALERT (non-blocking reminder, after D-2c) | Set the production `alert_email`; it takes effect at the next deploy, and the SNS subscription must be confirmed | Subscription confirmed |
| R-RUN (after D-3b) | Actions, "Recompute yields", Run workflow on `main` | The run URL showing `done: true` |
| R-GATE (after D-4b and R-RUN) | D-4b deployed and smoke green; live `GET /v1/screener/bonds/{isin}` shows `yieldToMaturity`; `YieldComputationDuration` from any real run (the recompute, an NSDL trigger, or a bhavcopy if one arrives) within the budget; no `yield-calculation-errors` alarm | The owner's checklist confirmation |

R-ALERT is not a dependency of R-GATE. The web's W-1 starts only after R-GATE.

### Merge triggers and procedure

What each workflow does when a PR merges:

| Repository | Workflow | Trigger |
|---|---|---|
| data-processing-service | `deploy.yml` | push to `main` (and by hand): deploys production; its smoke follows |
| data-processing-service | `smoke.yml` | `workflow_run` of Deploy, after success |
| data-processing-service | `ci.yml` | pull requests; on push only checks |
| data-processing-service | `load.yml` | pull requests only (touching `screener/**`, `db/migration/**`, and `bondyield/**` from D-2c) |
| data-processing-service | `destroy-application.yml`, `recompute-yields.yml` | `workflow_dispatch` only |
| bond-screener-web | `deploy.yml` | push to `main` |

**One at a time** (owner answer, 2026-12-21): merge one PR; wait for Deploy and Smoke to succeed on the merge SHA; then retarget, rebase, rerun CI and re-review the next PR; repeat. Merging deploys, so there is no "merge without deploy".

Numbered steps for S-DPS and S-READ:

1. Merge D-0, D-1a, D-1b, D-1c, D-1d in order, one at a time as above.
2. **D-2a hold.** Before merging D-2a, confirm that D-2c's integration tests and D-3a's I-YLD-06 are green on their stacked heads (V15 is frozen once merged). Then merge D-2a. bond-page-data's V16 may merge only after D-2a is deployed.
3. S-READ's D-4a starts only after D-2a has merged and deployed. Because of step 2, that is wave 7 on paper (dag.py cannot express the pre-merge hold); it starts after D-2a has merged and deployed, in practice about waves 9-10, still earlier than D-3b and R-RUN. D-4a then D-4b merge in order, interleaved with D-2b onwards.
4. Merge D-2b, D-2c, D-3a, D-3b in order. R-RUN follows D-3b; R-GATE follows D-4b and R-RUN; W-1 follows R-GATE.
5. D-5 and the close-out proceed regardless of R-ALERT. R-ALERT is closed on the owner's confirmation or reported open in the final report; its tech-debt row (the pending production `alert_email`) stays until it is set.

**A failed deploy or smoke**: stop. Give the owner the run URL. Production may be partial, because `apply` runs before migrate and promote. Never edit a merged V15 (checksum failure). Fix forward with a `fix/` PR; a schema fix takes a new migration number, so bond-page-data renumbers. Agents never rerun `deploy.yml`. The rest of the stack stays unmerged and is rebased onto the fix.

**bond-page-data** (V16, decisions 0022+, read OpenAPI 1.9.0): its OpenAPI and read-side merge is held until this feature's W-1 merges, so the web's resync to 1.8.0 never picks up unchecked 1.9.0 changes. Its design may proceed. Its V16 migration merges only after D-2a (V15) has merged and deployed, otherwise Flyway treats V15 as out of order and the deploy stops (owner: follow only this feature's migration). It rebases after D-4b.

### dag.py warnings

- R-RUN, R-ALERT, R-GATE (release tasks): intended; the orchestrator stops and asks the owner.
- Stacks S-RUN, S-ALERT, S-GATE (bottom task not a design task): owner-only one-task stacks, no PR, so no design PR applies.
- Stack S-READ: its design is D-0 in S-DPS (HLD, LLD and test IDs are in that one docs PR); the stack starts from `main` after D-2a.
- Stack S-CLOSE: a docs-only closing PR on `main` after the webapp finishes; the design PR was D-0.

## Progress log

- 2026-12-21: G2 approved; task DAG written (G3 approved 2026-12-21).
- 2026-12-20: G1 approved; design written in `docs/bond-yield` (D-0), not yet committed.
- 2026-12-21: D-0 to D-4b merged one at a time, in the order of the merge procedure above (PRs table); every merge to `main` deploys. Two branch names differ from the DAG's: D-1b was `feat/bond-yield-cashflows` and D-2b `feat/bond-yield-application`; the tasks.json here records the real names.
- 2026-12-21: the I-YLD-07 yield load budgets were raised from 2 s and 1 s to 3 s and 1.5 s after GitHub runner measurements of 1.97 to 2.0 s and 1.04 s for the warm passes (the design estimate of 1 s and 0.5 s is exceeded); recorded in tech debt.
- 2026-12-22: R-RUN, the first production recompute: 1,854 bonds, 20,221 summaries, one batch. Outcomes: AVAILABLE 15,582; NO_CASH_FLOWS 2,414; INCONSISTENT_SCHEDULE 1,407; OUT_OF_RANGE 645; MISSING_FUTURE_AMOUNTS 160; MATURED 12; CALCULATION_ERROR 1. Follow-ups are in tech debt.
- 2026-12-22: the webapp's W-0, W-1 and W-2a are merged; W-2b (bond-screener-web #55) is in review. D-5 (this PR) moves the plan to `completed/` and records the status and tech debt. R-ALERT (the production `alert_email`) stays open as a tech debt row.


## Date to watch (resolved)

bond-page-data's stored source files expire about 18-19 Jan 2027, so D-2a (V15) had to deploy by 2027-01-08. It merged and deployed on 2026-12-21 (#137), so the date no longer applies; bond-page-data's V16 follows V15.
