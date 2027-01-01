# Yield price basis

Status: design approved at G2 on 2026-12-22 (written 2026-12-22, revised after design review round 1; rebased onto `main` at `53f78c0`, `bond-page-data`'s D-0 merged).

Goal: data-processing-service ingests BSE's reported trades (`icdm`), decides for each bond whether its BSE close includes accrued interest (`CLEAN`, `DIRTY`, `ACCRETED`; source `SOURCE`, `INFERRED`, `DEFAULT`), computes all three yields on that basis with a corrected cumulative rule (calculation version 2), stores the basis on every record, recomputes a bond whose basis changes, and sends the basis in the read API; data-fetch-service delivers the `icdm` member; bond-screener-web shows one line for a non-clean basis. Decision records: [0027](../../decisions/0027-bse-reported-trades-dataset.md), [0028](../../decisions/0028-bond-price-basis.md) and [0029](../../decisions/0029-yield-calculation-version-2.md), and the amendment of [0026](../../decisions/0026-reprocess-stored-source-files.md)'s selection.

- Requirement (authoritative for scope): [requirement.md](yield-price-basis/requirement.md), G1 approved 2026-12-22
- High-level design (authoritative across repositories): [yield-price-basis-hld.md](../../specs/yield-price-basis-hld.md), on GitHub at <https://github.com/maverickuser/data-processing-service/blob/main/docs/specs/yield-price-basis-hld.md>
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) section 26, and sections 2.1, 5.1, 17.1, 17.3, 20.3, 20.12, 22.1, 23.5, 23.8, 24.1 to 24.11 and 25.2; test cases U-YLD-17 to U-YLD-26, U-CSV-15, U-CON-07, U-ADM-10, U-SCR-41, I-YLD-09 to I-YLD-13, I-CSV-11, I-ADM-09, I-DB-09, I-READ-13 (and U-ADM-07, I-ADM-08 extended) in [testing-strategy.md](../../engineering/testing-strategy.md)
- Fetch plan: <https://github.com/maverickuser/data-fetch-service/blob/main/docs/plans/active/yield-price-basis.md> (decision 0006)
- Webapp plan: <https://github.com/maverickuser/bond-screener-web/blob/main/docs/plans/active/yield-price-basis.md> (decision 0019)
- Depends on `bond-page-data` (G2 approved 2026-12-22; its D-0 is on `main`): V16, read OpenAPI 1.9.0 and the reprocess command (D-3a) come first, and its task D-2 replaces the bhavcopy fixture `BSE_fgroup01012026.csv` with the real header (this feature does not touch the bhavcopy contract).

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-22 |
| G2 | HLD, LLD sections, decision records 0027–0029 and the 0026 amendment (and fetch 0006, web 0019), test IDs, plans, the answers below | approved 2026-12-22 (owner answers below) |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | approved 2026-12-22 |

## Owner decisions at G2 (2026-12-22)

Answered by the owner: **Q1** population (c) (like-for-like bonds); **Q2** the refined cumulative rule confirmed; **Q3** option (C), decide after the backfill; **G2** approved with these answers, DPS shipping before fetch and the silent `CLEAN`/`DEFAULT` default as recorded. The questions below keep their original text for the record.

- **Q1 — Validation population (AC-8). Proposed: population (c).** AC-8 compares the version 2 XIRR on the `fgroup` close with BSE's weighted average yield, which are different trades. The target (median ≤ 10 bp, ≥ 80% within 25 bp; relaxed by the owner on 2026-12-24 to median ≤ 20 bp, ≥ 60% within 25 bp, decision 0030) is asserted on **(c)**: every bond and day in both files whose close is within 0.25 per ₹100 of BSE's price or of BSE's price plus the exact accrued interest, whatever basis was decided, so the population does not depend on the decision under test. Reported beside it: the share of (c) whose decided basis is the nearer price; an inference holdout (each `SOURCE` bond decided again without its reported prices, steps 2 and 4 only); the vote distribution with exact accrued interest from NSDL schedules; population (a), the whole overlap. This is checked in R-VALIDATE, before D-2b merges. **If the target is missed**, D-2b does not merge and the owner decides: change thresholds (free until D-2b), remove step 4, change the population or target (a requirement change), or stop. None of these figures has been computed yet; D-3 computes them.
- **Q2 — Cumulative rule (AC-4). Proposed: keep the refined rule.** Read literally, "every interest payment due after settlement falls on the final redemption date" also holds for a regular coupon bond in its final period, which would then accrue nothing and show about double its yield in its last year. A bond is cumulative only when its final interest period is not a regular one: no earlier coupon date, or the latest one more than 375 days before the final date, or a final interest above 50% a year of the remaining principal (decision 0029, LLD 24.3 step 3). `INE039A09OG1` is cumulative under it either way its stale entry is dated. The design review agrees.
- **Q3 — AC-5's bond `INE027E07AL1`.** Approved AC-5 reads "gives an XIRR of about 9.0% on its decided basis". The bond is in neither local `icdm` file, and the price-path fit does not decide it on the stored days (its points do not cross a coupon boundary), so today the rule leaves it `CLEAN`/`DEFAULT`, where it shows "Unusual price". Three options:
  - **(A) Amend AC-5** to "on the `DIRTY` basis its XIRR is about 9.0%" (U-YLD-19) and accept that the bond may stay hidden as `OUT_OF_RANGE`. This is a change to the approved requirement's wording.
  - **(B) Add a range step** (a requirement change; **chosen by the owner at R-VALIDATE on 2026-12-24, implemented in D-2a4 as step 5 of LLD 26.4, decision 0030**): `DIRTY`/`INFERRED` when, at the bond's latest building day, the XIRR on the `CLEAN` basis is out of range, the XIRR on the `DIRTY` basis is in range, `a ≥ 1.0` per ₹100, and no reported-price vote opposes; since D-2a5 (owner, 2026-12-24, after a BSE spot check of 4 bonds) also only when the XIRR on `DIRTY` is within 3 percentage points of the bond's coupon rate, inclusive, and never for a bond without a coupon rate. Risks: a wrong price that happens to fall in range on `DIRTY` (a stale close, a distressed bond, a single odd lot) is labelled dirty and shown with a plausible yield instead of being hidden; the basis becomes coupled to the yield range; it can change when a later price moves the clean yield back in range. Chosen at R-VALIDATE and implemented in D-2b (or in a follow-up to D-2a merged before D-2b); it ships only if D-3 shows no `SOURCE` decision contradicting it.
  - **(C) Defer the choice (recommended).** R-ICDM-BACKFILL fetches `icdm` for the bond's 12 trading days of 13 October to 18 December, where its accrued interest is about 4.5 to 6 per ₹100, far above the 1.0 minimum for a vote. It is decidable before D-2b because the backfill is a required predecessor of D-3, R-DATA part 2 copies the backfill runs' stored `icdm` files, and D-3 reports the bond's votes and decision (LLD 26.10, item 8). If it has 2 or more votes, AC-5 holds as written (`DIRTY`/`SOURCE` if the votes say dirty). Otherwise the owner chooses (A) or (B) at R-VALIDATE, from the same report, which always counts the bonds the range step would decide and how many of them a `SOURCE` decision contradicts (item 7).
- **Recorded: rollout order.** Data-processing-service before the fetch service (HLD section 8), against the requirement's "fetch first": the fetch service treats this service's `400` for an unknown dataset as terminal (verified by the design review).
- **Recorded: the silent default.** A `CLEAN`/`DEFAULT` bond shows no line (AC-10). Alternative for the owner: a neutral line for `DEFAULT` ("We could not check whether BSE's price includes interest"). Not adopted.

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys; each PR is safe to deploy on its own.

1. **D-0 Design documents** (`docs/yield-price-basis`): HLD, LLD section 26 and the section edits (5.1 footer rule, 20.3 counts, 23.5 reader row, 24.7 idempotency, 25.2 amendment), decisions 0027–0029, the status lines of 0021 and 0026, `bond-yield-hld.md`'s superseded parts, test IDs, tech debt, this plan.
2. **D-1a V17** (merge condition, the owner confirms: no NSDL, BSE or reported-trades job queued or processing, not between 20:00 IST and that day's bhavcopy processing, and no `recompute-yields` or `reprocess-sources` run; V17 takes `security_yields`' exclusive lock for its checks and adds foreign keys to `securities`, LLD 26.2): `security_reported_trade_summaries`, `security_price_bases` (with `inferred_slope_error`), `security_yields.price_basis` and `price_basis_source` with the pair check (no version clause), grants. I-DB-09; I-DB-01 (sixteen tables), I-YLD-08 extended. After `bond-page-data`'s D-1a (V16).
3. **D-1b Reported-trades dataset**: contracts `bse-icdm-csv-v1` and `bse-icdm-mapping-v1` (added to `check_contracts.rb`), the contract key `file.footer` and `CsvFileReader`'s `bseNote` rule, `slashDateToDash`, `InputRules.BSE_ICDM_TRADES`, `JobCounts` for the URN, `ReportedTradesHandler`, `PublishReportedTrades` with `JdbcReportedTradeRepository` (no review yet: `PriceBasisReviewer` is a no-op bean until D-2b), submission OpenAPI 1.1.0, fixture `BSE_icdm01102026.csv` with its real tail, AGENTS.md (purpose, six contracts). The reprocess dataset filter of LLD 25.2 is task D-1c (blocked until bond-page-data's D-3a merges; skipped if D-3a ships the filter). U-CSV-15, U-CON-07, U-ADM-10, I-CSV-11 (failure injection included), I-ADM-09. No existing contract changes, so no queue condition.
4. **D-2a Calculation version 2 domain and cost**: `AccrualTimeline` (`buildsAt`), the cumulative rule, `PriceBasisDecision`, `BasisEvidenceDay`, `PriceBasisDecider` (26.4 as revised), `BondYieldCalculator.calculate(prices, inputs, decision)` and `VERSION` 2; `RecordBondYields` and `RecomputeBondYields` pass `CLEAN`/`DEFAULT` until D-2b; `BondYieldInputs.evidenceFor` and its JDBC adapter, not called by any write; I-YLD-07 runs the history read and the decisions in its gated file run. Golden and real-bond fixtures. U-YLD-17 to U-YLD-22; U-YLD-04 to U-YLD-06 extended. Touches `bondyield/**`, so `load.yml` runs. **Record I-YLD-07's result in the progress log before D-2b**; D-2a3 adds the run reuse of LLD 26.4; if its run with the reuse misses 3 s the file gate becomes 4 s (requirement Performance, conditional amendment), above 4 s D-2a3 stops for the owner; the 120-day fit cap of LLD 26.6 is not applied without its own owner acceptance, in D-2a3 or D-2b1. **D-2a deploys the version 2 cumulative rule before the validation**: its records use `CLEAN`/`DEFAULT` (the old price convention with the corrected cumulative rule). If R-VALIDATE ends in "stop", those version 2 `CLEAN`/`DEFAULT` records stay live.
5. **D-3 Validation harness**: `fixtures/yield/price-basis/` (`extract_inputs.py`, reading archives, stored `fgroup` files and the backfill runs' stored `icdm` files, `inputs.csv`, README with the results) and `PriceBasisValidationTest`, excluded from `make test-unit` and CI and run by its own `make` target added here (and listed in AGENTS.md), reporting LLD 26.10 items 1 to 8 (item 7: the range step's would-be decisions, always; item 8: `INE027E07AL1`'s votes and decision). U-YLD-26. Needs R-ICDM-BACKFILL, both parts of R-DATA and Q1. The results are recorded here, before D-2b: a threshold change, or removing step 4, happens at no version cost.
6. **D-2b Review in every write path** (after R-VALIDATE is met, and so after R-ICDM-BACKFILL: the first decisions are `NEW` and recompute nothing; plus the range step if Q3 (B) was chosen): `BondPriceBases` and its adapter, `ReviewPriceBases` (a basis change recomputes every stored summary), `ReviewReportedTradeBases` (replaces the no-op), the bhavcopy, NSDL and recompute wiring, logs (`PriceBasisCounts` is in D-1b2) and `YieldPriceBasis`, I-YLD-07's basis-change run. U-YLD-23 to U-YLD-25, I-YLD-09 to I-YLD-13. Split into a stack if over 400 production lines (ports and adapters first, wiring second). From this merge the thresholds are frozen (a change is a new calculation version).
7. **D-4 Read OpenAPI 1.10.0**: `PriceBasis` and `PriceBasisSource` in `screener.domain`, the details read and response, the OpenAPI (YAML and JSON). U-SCR-41, I-READ-13; I-SCR and smoke unchanged. After `bond-page-data`'s D-4b3 (1.9.0).
8. **D-5 Close**: after the web's W-2 and the fetch's F-2, move this plan and its requirement to `docs/plans/completed/`, update `implementation-status.md` and `tech-debt.md`.

Owner steps (agents never run them):

- **R-FETCH**: run the fetch service's Release (`release.yml`, package, plan, apply) after its F-1 merges and once the reprocess dataset filter of LLD 25.2 is on `main`; check the next weekday's 20:05 IST `daily-icdm` run completed and its job here is `COMPLETED`.
- **R-ICDM-BACKFILL**: one `daily-icdm` run per weekday from the earliest BSE trade date this service stores (`pending`: the owner reads it before starting, for example from the oldest bhavcopy job) to the weekday before the first scheduled `daily-icdm` run's trade date after the release, one at a time and never while `bond-page-data`'s R-RUN is reprocessing (fetch runbook, "Backfill past days of a dataset"); a holiday's run fails with `SOURCE_NOT_FOUND`, which is expected. **Required before D-3** (and so before R-VALIDATE and D-2b): its stored `icdm` files give the validation reported prices for every stored day (a much larger population (c) and holdout than the two local days) and settle Q3 (C); and because the reviewer is a no-op until D-2b, the reported trades are only stored, so D-2b's first decisions are `NEW` and recompute nothing.
- **R-DATA part 2** (after R-ICDM-BACKFILL, within 30 days of its runs): read-only copies, into a new empty folder, of the backfill runs' stored `icdm` files `runs/*/raw/icdm-trades/*/BSE_icdm*.csv`.
- **R-DATA part 1** (before 2027-01-18, when the 2026-12-20 artifacts expire): read-only copies, into a new empty folder, of the fetch artifact bucket's `runs/*/downloads/debt-bhavcopy/*/DEBTBHAVCOPY*.zip` and the stored `fgroup` files `runs/*/raw/debt-bhavcopy/*/BSE_fgroup*.csv` of every stored day (the bucket is the fetch Terraform output `artifact_bucket`) and of the `coupon-details` and `instrument-details` JSON of the ISINs in both `fgroup` and `icdm`; `unzip -l` one archive to confirm it holds `icdm` (the calibration README says the archives hold `fgroup` only; the 2026-12-20 listing shows whole archives of 25.5–33.4 KB, the size range of the 21 September archive that holds all three members).
- **R-VALIDATE** (before D-2b merges): read D-3's report and record in the progress log: the target on population (c) met; the holdout's pass mark (step 4 is kept only with no disagreement with a `SOURCE` decision; only if, even with the backfilled reported prices of every stored day, the holdout has fewer than about 5 step 4 decisions does the owner decide whether to keep it); a spot check of 10 bonds' yields against BSE's site (the harness's version 2 yields may be used); the Q3 choice if not (C). On a miss: change the thresholds, remove step 4, or stop, all before D-2b.
- **R-RECOMPUTE**: Actions, "Recompute yields" on `main` (LLD 24.8), after D-2b is deployed and R-ICDM-BACKFILL is done; record the answer's counts. It must follow D-2b closely: from D-2a to here new records are version 2 on `CLEAN`/`DEFAULT`.
- **R-GATE**: D-4 deployed, smoke green, R-RECOMPUTE done, and a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` answers `yieldToMaturity.priceBasis`. Then the webapp's W-1 may merge.

## Cross-branch items

| Item | Owner | Needed by | State |
|---|---|---|---|
| Decisions 0022–0026, LLD section 25 on `main` | `bond-page-data` D-0 | this D-0 | done (`53f78c0`) |
| V16 on `main` | `bond-page-data` D-1a | D-1a | done (#147, `5e20fe0`) |
| Reprocess selection reads only the selected dataset's jobs (LLD 25.2 as amended here) | `bond-page-data` D-3a (not built; follows its D-1b), or this feature's D-1c if D-3a has merged without it (D-1c is blocked until D-3a merges) | R-FETCH | open; checked when D-3a merges and before R-FETCH |
| Read OpenAPI 1.9.0 on `main`; web resync to 1.9.0 | `bond-page-data` D-4b3, W-1 | D-4, web W-1 | open (conditions, not DAG edges) |
| Real-header bhavcopy fixture | `bond-page-data` D-2 | none (the requirement's fixture conflict is settled there) | open |

## PRs

| Task | Branch | PR | State |
|---|---|---|---|

## Task DAG

Generated from [yield-price-basis/tasks.json](yield-price-basis/tasks.json) by `dag.py mermaid` and `dag.py waves`. G3 approved 2026-12-22.

Task split against the HLD's rollout (section 8), to keep each PR within about 400 production lines and safe to deploy alone: D-1b is D-1b1 (contracts, footer rule, fixture; loaded but unused) and D-1b2 (admission, handler, publication, `PriceBasisCounts` and the no-op reviewer port, submission OpenAPI 1.1.0); **D-1c** is the reprocess selection by dataset (LLD 25.2), blocked until bond-page-data's D-3a has merged; D-2a is D-2a1 (`AccrualTimeline`, the enums, no call site), D-2a2 (calculation version 2 on `CLEAN`/`DEFAULT`) and D-2a3 (decider, history read, 450-bond I-YLD-07); D-2b is D-2b1 (ports, adapter, `ReviewPriceBases`, not wired, 250-summary I-YLD-07 with the review, fit-cap fallback) and D-2b2 (wiring, logs, metrics); D-3 is the harness and **D-3b** its report in its own PR. R-DATA is R-DATA-1 and R-DATA-2. Every implementation task updates `docs/plans/implementation-status.md` in its own PR. The fetch and web tasks are in the same DAG and in their own plans.

Test and fixture split: I-CSV-11 and U-YLD-24 are split between D-1b2 (trigger on `security_reported_trade_summaries`; the publication part, against the no-op reviewer) and D-2b2 (trigger on `security_price_bases`; the review part). U-YLD-17: D-2a1 delivers `AccrualTimelineTest`, D-2a2 `YieldCashFlowsTest`. U-ARCH-02: D-2a1 (the enums in `screener.domain`) and D-1b2 (the publication port). U-YLD-13 is D-2b2's. Fixtures: D-2a2 owns the calculator fixtures (`golden.json` basis cases; `INE039A09OG1`, `INE027E07AL1`); D-2a3 owns the decider histories of `INE532F07GZ4`, `INE733E07JI1`, `INE787H07420`, `INE423A07534`. Test IDs on release tasks are read only (none listed).

**Merge conditions** (the orchestrator asks the owner before each merge): **D-1a**: no NSDL, BSE or reported-trades job queued or processing, not between 20:00 IST and that day's bhavcopy processing, and no `recompute-yields` or `reprocess-sources` run (V17 takes `security_yields`' exclusive lock for its checks and adds foreign keys to `securities`, LLD 22.1, 26.2). D-1b1 and D-1b2 change no existing contract, so no queue condition. **D-2b2** is held until R-VALIDATE is recorded, R-ICDM-BACKFILL is done and both I-YLD-07 results (D-2a3's and D-2b1's) are in the progress log; merge it outside about 18:00-22:00 IST. No recompute-running condition is needed on D-2a2 or D-2b2, because the recompute workflow and Deploy share the deploy concurrency group and cannot overlap. Ask the owner for **R-RECOMPUTE** only when no DPS Deploy is running or pending on `main`, and merge nothing to DPS `main` (bond-page-data's PRs included) until it has finished; D-4 therefore depends on R-RECOMPUTE.

**Cross-feature dependencies with `bond-page-data`** (its `tasks.json` is on `main`; those tasks are not in this DAG, so the edges below are conditions the orchestrator checks):

| This task | Waits for | State on 2026-12-22 |
|---|---|---|
| D-1a (V17) | bond-page-data D-1a (V16) | merged (#147) |
| **D-1c** and R-FETCH | the reprocess dataset filter of LLD 25.2: D-1c is blocked until bond-page-data's **D-3a** merges, then adds the filter and the two-dataset cases of U-ADM-07 and I-ADM-08, or is skipped if D-3a shipped them (the orchestrator then sets D-1c merged with pr = D-3a's PR URL and a note that D-3a shipped the filter). R-FETCH depends on D-1c or that recorded fact | D-3a is `planned`, not built (it follows bond-page-data's D-1b NSDL v5, itself `planned`). Its task text in `tasks.json` does not name the filter: it implements it from LLD 25.2 as amended in this feature's D-0, so D-0 must be on `main` first. The orchestrator checks `ReadmitStoredJobs` on `main` when D-3a merges and before asking the owner for R-FETCH; D-3a's implementer is also told to build the filter from LLD 25.2 |
| D-4 | bond-page-data D-4b3 (read OpenAPI 1.9.0) | `planned` |
| W-1 (web) | bond-page-data W-1 (resync to 1.9.0) | `planned` |

**Dates to watch.** R-DATA-1 before 2027-01-18 (the 2026-12-20 artifacts expire; it needs no code, so start it now). R-FETCH waits for the dataset filter, which may arrive with bond-page-data's D-3a (its D-3c is due about 2027-01-13): the backfill, R-DATA-2 (within 30 days of each backfill run) and D-3 follow it.

**Owner-only steps.** R-DATA-1, R-DATA-2, R-ICDM-BACKFILL, R-FETCH, R-VALIDATE, R-RECOMPUTE and R-GATE are owner steps; agents never run `release.yml` (fetch), `recompute-yields.yml`, `deploy.yml` or a fetch run.

```mermaid
flowchart TD
  subgraph S-DPS-DESIGN["S-DPS-DESIGN · data-processing-service"]
    D-0["D-0: Design documents: HLD, LLD section 26 and edits to 5.1, 20.3, 22.1, 23.5, 24.x and 25.2 (reprocess selection by dataset), decisions 0027-0029, test IDs, tech debt, plan, requirement, tasks.json<br/>design · planned"]
  end
  subgraph S-DPS-DB["S-DPS-DB · data-processing-service"]
    D-1a["D-1a: Migration V17: security_reported_trade_summaries, security_price_bases (with inferred_slope_error), security_yields.price_basis and price_basis_source with the pair check (no version clause), foreign keys to securities, grants to the worker and recompute roles only<br/>code · planned"]
  end
  subgraph S-DPS-ICDM["S-DPS-ICDM · data-processing-service"]
    D-1b1["D-1b1: Reported-trades contracts bse-icdm-csv-v1 and bse-icdm-mapping-v1 (added to check_contracts.rb), the contract key file.footer and CsvFileReader's bseNote rule, slashDateToDash, JobCounts for the URN, real-tail fixture BSE_icdm01102026.csv<br/>contract · planned"]
    D-1b2["D-1b2: Reported-trades dataset end to end: InputRules.BSE_ICDM_TRADES (admission), ReportedTradesHandler, PublishReportedTrades with JdbcReportedTradeRepository, ReportedTradeSummary and PriceBasisCounts, PriceBasisReviewer port with a no-op bean until D-2b2, submission OpenAPI 1.1.0, Dataset dimension on JobOutcome and RunDuration, log 'Reported trades published', AGENTS.md (purpose, six contracts)<br/>code · planned"]
  end
  subgraph S-DPS-REPROCESS["S-DPS-REPROCESS · data-processing-service"]
    D-1c["D-1c: Reprocess selection by dataset (LLD 25.2 as amended): steps 1 and 4 of ReadmitStoredJobs read only jobs of the selected dataset (dataset_urn filter), with the two-dataset cases of U-ADM-07 and I-ADM-08<br/>code · blocked"]
  end
  subgraph S-DPS-YIELD["S-DPS-YIELD · data-processing-service"]
    D-2a1["D-2a1: AccrualTimeline (of, buildsAt, accruedAt, periodOf, cumulativeAt with the refined cumulative rule: 375 days, 0.50 a year, no earlier coupon) and the PriceBasis and PriceBasisSource enums in screener.domain; pure domain, unused by any write<br/>code · planned"]
    D-2a2["D-2a2: Calculation version 2: PriceBasisDecision record, BondYieldCalculator.calculate(prices, inputs, decision) with dirty and clean price per basis, cumulative rule used by the cash flows, VERSION 2; RecordBondYields and RecomputeBondYields pass CLEAN/DEFAULT, records store price_basis and price_basis_source; golden and real-bond fixtures gain the basis, INE039A09OG1 and INE027E07AL1<br/>code · planned"]
    D-2a3["D-2a3: PriceBasisDecider (reported-price votes, price-path inference, decision order), BasisEvidenceDay, evidenceFor on BondYieldInputs with its JDBC adapter (the one bounded history read), not called by any write; I-YLD-07 extended: history read of 450 bonds x 250 days and the decisions<br/>code · planned"]
  end
  subgraph S-DPS-VAL["S-DPS-VAL · data-processing-service"]
    D-3["D-3: Validation harness outside CI: fixtures/yield/price-basis/ (extract_inputs.py run with python3 -I, inputs.csv, README with the results), PriceBasisValidationTest, its own make target (listed in AGENTS.md) reporting LLD 26.10 items 1 to 8 including the range step's would-be decisions and INE027E07AL1's backfilled votes<br/>test · planned"]
    D-3b["D-3b: Validation report: the harness's LLD 26.10 items 1 to 8 run on the owner's copies, written into fixtures/yield/price-basis/README.md and the plan's progress log, on a reviewed head<br/>docs · planned"]
  end
  subgraph S-DPS-REVIEW["S-DPS-REVIEW · data-processing-service"]
    D-2b1["D-2b1: BondPriceBases port and JdbcBondPriceBases (decisionsFor, upsert, relabel), ReviewPriceBases (NEW, UNCHANGED, SOURCE_CHANGED, BASIS_CHANGED: a basis change recomputes every stored BSE summary of the bond in the same transaction), not wired into any write<br/>code · planned"]
    D-2b2["D-2b2: Review in every write path: bhavcopy (RecordBondYields), NSDL and recompute (RecomputeBondYields) call ReviewPriceBases and compute on the decisions in force; ReviewReportedTradeBases replaces the no-op PriceBasisReviewer; YieldPriceBasis metric, Trigger=icdm on YieldComputation, log fields on Yields recorded, Yields recomputed, Yield recompute batch, Reported trades published and Price basis changed; the range step if Q3 (B) was chosen<br/>code · planned"]
  end
  subgraph S-DPS-READ["S-DPS-READ · data-processing-service"]
    D-4["D-4: Read OpenAPI 1.10.0: yieldToMaturity.priceBasis and priceBasisSource (screener.domain enums on BondYield), the details read statement and response, YAML and JSON twin, AGENTS.md routes<br/>code · planned"]
  end
  subgraph S-DPS-CLOSE["S-DPS-CLOSE · data-processing-service"]
    D-5["D-5: Close the plan: move docs/plans/active/yield-price-basis(.md) and its requirement to docs/plans/completed/, update implementation-status.md and tech-debt.md<br/>docs · planned"]
  end
  subgraph S-R-DATA-1["S-R-DATA-1 · data-processing-service"]
    R-DATA-1["R-DATA-1: OWNER: before 2027-01-18 (the 2026-12-20 artifacts expire) copy read-only, into a new empty folder, the fetch artifact bucket's runs/*/downloads/debt-bhavcopy/*/DEBTBHAVCOPY*.zip and the stored fgroup files runs/*/raw/debt-bhavcopy/*/BSE_fgroup*.csv of every stored day, plus the coupon-details and instrument-details JSON of the ISINs in both fgroup and icdm; unzip -l one archive to confirm it holds icdm (agents never run it)<br/>release · planned"]
  end
  subgraph S-R-BACKFILL["S-R-BACKFILL · data-fetch-service"]
    R-ICDM-BACKFILL["R-ICDM-BACKFILL: OWNER: one daily-icdm run per weekday from the earliest BSE trade date data-processing-service stores (pending: the owner reads it, for example from the oldest bhavcopy job) to the weekday before the first scheduled daily-icdm run's trade date after the release, one at a time, never while bond-page-data's R-RUN is reprocessing (fetch runbook, 'Backfill past days of a dataset'); a holiday's run fails SOURCE_NOT_FOUND, which is expected<br/>release · planned"]
  end
  subgraph S-R-DATA-2["S-R-DATA-2 · data-processing-service"]
    R-DATA-2["R-DATA-2: OWNER: within 30 days of the backfill runs, copy read-only, into a new empty folder, the backfill runs' stored icdm files runs/*/raw/icdm-trades/*/BSE_icdm*.csv (agents never run it)<br/>release · planned"]
  end
  subgraph S-R-VALIDATE["S-R-VALIDATE · data-processing-service"]
    R-VALIDATE["R-VALIDATE: OWNER GATE before D-2b2 merges: read D-3's report and record in the plan's progress log: the population (c) target met; the holdout's pass mark (step 4 kept only with no disagreement with a SOURCE decision); a spot check of 10 bonds against BSE's site; the Q3 outcome (C settled by INE027E07AL1's votes, else the owner chooses A or B). On a miss: change thresholds, remove step 4, or stop<br/>release · planned"]
  end
  subgraph S-R-RECOMPUTE["S-R-RECOMPUTE · data-processing-service"]
    R-RECOMPUTE["R-RECOMPUTE: OWNER: Actions, 'Recompute yields' on main (LLD 24.8) after D-2b2 is deployed and smoke is green; record the answer's counts (agents never run it)<br/>release · planned"]
  end
  subgraph S-R-GATE["S-R-GATE · data-processing-service"]
    R-GATE["R-GATE: OWNER GATE: D-4 deployed and smoke green, R-RECOMPUTE done, and a live GET https://bonds.kagent.app/v1/screener/bonds/{isin} answers yieldToMaturity.priceBasis<br/>release · planned"]
  end
  subgraph S-FETCH-DESIGN["S-FETCH-DESIGN · data-fetch-service"]
    F-0["F-0: Design documents: LLD sections 1, 5, 6, 11 and 16 (criterion 14), decision 0006, runbook ('Backfill past days of a dataset'), plan<br/>design · planned"]
  end
  subgraph S-FETCH["S-FETCH · data-fetch-service"]
    F-1["F-1: The daily-icdm event: config/events.yaml, URN check, manifestInputs case (one job BSE_icdm{ddMMyyyy}.csv), BuildSubmission, client OpenAPI 1.1.0, schedules.tf precondition for exactly two schedules, smoke runner checks both, make sync-processing-docs from DPS main (submission OpenAPI 1.1.0), AGENTS.md BSE invariant<br/>code · planned"]
  end
  subgraph S-R-FETCH["S-R-FETCH · data-fetch-service"]
    R-FETCH["R-FETCH: OWNER: Actions, Release (release.yml: package, plan, apply) from fetch main, after F-1 merged and with the reprocess dataset filter of LLD 25.2 on data-processing-service main; then check the next weekday's 20:05 IST daily-icdm run completed and its job there is COMPLETED (agents never run it)<br/>release · planned"]
  end
  subgraph S-FETCH-CLOSE["S-FETCH-CLOSE · data-fetch-service"]
    F-2["F-2: Close the plan: move docs/plans/active/yield-price-basis.md to docs/plans/completed/ and record the release in implementation-status.md<br/>docs · planned"]
  end
  subgraph S-WEB-DESIGN["S-WEB-DESIGN · bond-screener-web"]
    W-0["W-0: Design documents: LLD sections 3.1, 4.2 ('Price basis', the ytm topic), 5 (read OpenAPI 1.10.0) and 11, decision 0019, test IDs U-WEB-47, U-WEB-48, I-WEB-27, plan<br/>design · planned"]
  end
  subgraph S-WEB["S-WEB · bond-screener-web"]
    W-1["W-1: Resync to read OpenAPI 1.10.0: sync_dps_openapi.sh copy and provenance, regenerated types, view types and shape checks with priceBasis and priceBasisSource, fixtures; renders nothing new<br/>contract · planned"]
    W-2["W-2: Render, after bond-trading-chart T9, whose priceBasisText it reuses: ytmKeyFigure.basis, one line in BondPage for DIRTY or ACCRETED (none for CLEAN), the ytm topic text for every basis and the default; closes the web plan (move to docs/plans/completed/, status file)<br/>code · planned"]
  end
  D-0 --> D-1a
  D-0 --> D-1b1
  D-1b1 --> D-1b2
  D-1a --> D-1b2
  D-0 --> D-1c
  D-0 --> D-2a1
  D-2a1 --> D-2a2
  D-1a --> D-2a2
  D-2a2 --> D-2a3
  D-2a3 --> D-3
  R-DATA-1 --> D-3
  R-DATA-2 --> D-3
  R-ICDM-BACKFILL --> D-3
  D-3 --> D-3b
  D-2a3 --> D-2b1
  D-1b2 --> D-2b1
  D-2b1 --> D-2b2
  R-VALIDATE --> D-2b2
  R-ICDM-BACKFILL --> D-2b2
  D-2b2 --> D-4
  R-RECOMPUTE --> D-4
  D-4 --> D-5
  D-2b2 --> D-5
  D-3b --> D-5
  W-2 --> D-5
  F-2 --> D-5
  R-GATE --> D-5
  R-RECOMPUTE --> D-5
  R-FETCH --> R-ICDM-BACKFILL
  R-ICDM-BACKFILL --> R-DATA-2
  D-3b --> R-VALIDATE
  D-2b2 --> R-RECOMPUTE
  R-ICDM-BACKFILL --> R-RECOMPUTE
  D-4 --> R-GATE
  R-RECOMPUTE --> R-GATE
  F-0 --> F-1
  D-1b2 --> F-1
  F-1 --> R-FETCH
  D-1c --> R-FETCH
  R-FETCH --> F-2
  R-ICDM-BACKFILL --> F-2
  W-0 --> W-1
  R-GATE --> W-1
  W-1 --> W-2
  class D-1c blocked
  classDef merged fill:#d3f9d8,stroke:#2b8a3e
  classDef approved fill:#e7f5ff,stroke:#1971c2
  classDef pr_open fill:#fff9db,stroke:#e67700
  classDef blocked fill:#ffe3e3,stroke:#c92a2a
```

Waves:

```text
wave 1: D-0 (data-processing-service), F-0 (data-fetch-service), R-DATA-1 (data-processing-service), W-0 (bond-screener-web)
wave 2: D-1a (data-processing-service), D-1b1 (data-processing-service), D-1c (data-processing-service), D-2a1 (data-processing-service)
wave 3: D-1b2 (data-processing-service), D-2a2 (data-processing-service)
wave 4: D-2a3 (data-processing-service), F-1 (data-fetch-service)
wave 5: D-2b1 (data-processing-service), R-FETCH (data-fetch-service)
wave 6: R-ICDM-BACKFILL (data-fetch-service)
wave 7: F-2 (data-fetch-service), R-DATA-2 (data-processing-service)
wave 8: D-3 (data-processing-service)
wave 9: D-3b (data-processing-service)
wave 10: R-VALIDATE (data-processing-service)
wave 11: D-2b2 (data-processing-service)
wave 12: R-RECOMPUTE (data-processing-service)
wave 13: D-4 (data-processing-service)
wave 14: R-GATE (data-processing-service)
wave 15: W-1 (bond-screener-web)
wave 16: W-2 (bond-screener-web)
wave 17: D-5 (data-processing-service)
```

### Merge triggers and procedure

What each workflow does when a PR merges:

| Repository | Workflow | Trigger |
|---|---|---|
| data-processing-service | `deploy.yml` | push to `main` (and by hand): deploys production in three steps (apply, migrate and promote, activate), then its smoke follows |
| data-processing-service | `smoke.yml` | `workflow_run` of Deploy on `main` |
| data-processing-service | `ci.yml` | pull requests; on push to `main` only checks |
| data-processing-service | `load.yml` | pull requests only, touching `screener/**`, `bondyield/**` or `db/migration/**` (D-1a, D-2a2, D-2a3, D-2b1, D-2b2, D-4); not part of `ci passed`, still required |
| data-processing-service | `recompute-yields.yml`, `reprocess-sources.yml` (from bond-page-data's D-3c), `destroy-application.yml` | `workflow_dispatch` only; owner only |
| data-fetch-service | `quality.yml` | pull requests and push to `main`: checks only, **no deploy** (F-0, F-1, F-2) |
| data-fetch-service | `release.yml` (package, plan, apply) | `workflow_dispatch` only: R-FETCH, owner only |
| bond-screener-web | `deploy.yml` | push to `main`: CI, Terraform, upload, S-WEB-01 (W-0, W-1, W-2) |

**What each merge deploys.**

| Merge | Effect in production |
|---|---|
| D-0, W-0 | redeploys unchanged code; F-0, F-2: nothing |
| D-1a | V17 (additive); first used by D-1b2 (reported trades) and D-2a2 (basis columns) |
| D-1c | the reprocess selection filters by dataset; no behaviour until the reprocess function exists |
| D-1b1 | nothing visible (contracts loaded, not admitted) |
| D-1b2 | the reported-trades dataset is admitted; nothing sends it until R-FETCH |
| D-2a1, D-2a3 | no behaviour (no call site) |
| D-3, D-3b | test resources, make target, docs; redeploys unchanged code |
| D-2a2 | **behaviour change**: calculation version 2 with the corrected cumulative rule, new records `CLEAN`/`DEFAULT` until D-2b2 and R-RECOMPUTE; older records stay version 1 |
| D-2b1 | no behaviour (not wired) |
| D-2b2 | decisions stored and used by every write; R-RECOMPUTE follows at once |
| D-4 | the details response gains `priceBasis` and `priceBasisSource` (additive); smoke follows |
| W-1 | resynced types and shape checks, nothing new rendered; W-2 shows the basis line |
| F-1 | nothing (the fetch service deploys only on R-FETCH) |
| D-5 | redeploys unchanged code |

**Hold (G3, Q-C):** D-2a2 and D-2a3 are not merged until R-FETCH is done; the orchestrator does not start them before then, although the DAG would allow it. **Before each DPS merge** (this feature's and bond-page-data's), check that no Deploy is running or pending on `main`. **One at a time:** merge one PR (squash, each rebased onto `main`); wait for Deploy and Smoke to succeed on the merge SHA; then retarget, rebase onto `main`, rerun CI (and `load.yml` where it applies) and re-review the next PR; repeat. Merging deploys in this repository and the web, so there is no "merge without deploy". Fetch merges run `quality.yml` only, so the fetch stack may merge as soon as it is approved, after its dependencies. Spurious CI failures (for example Maven Central `429`) are rerun.

**Cross-repository order.** D-1a, D-1b1, D-1b2 (deployed, smoke green) then F-1; then the owner's R-FETCH (after D-1c, or D-3a's filter), R-ICDM-BACKFILL (to the weekday before the first scheduled run's trade date after the release; never while bond-page-data's R-RUN is reprocessing), R-DATA-2; D-2a1 can merge from D-0 onward, and D-2a2 and D-2a3 only after R-FETCH is done (hold, G3 Q-C); D-3 then R-VALIDATE; D-2b1 any time after D-2a3 and D-1b2; D-2b2 after R-VALIDATE and R-ICDM-BACKFILL; R-RECOMPUTE; D-4 (after bond-page-data's D-4b3) and R-GATE; web W-1 (after bond-page-data's W-1) and W-2; F-2; D-5.

**A failed deploy or smoke:** stop. Give the owner the run URL. Production may be partial, because `apply` runs before migrate and promote. Never edit a merged V17 (checksum failure); fix forward with a `fix/` PR, and a schema fix takes a new migration number. Agents never rerun `deploy.yml`. Nothing else merges until the fix has deployed; open PRs are rebased onto it.

**Rollback** (HLD section 8): web W-2 then W-1 first; then DPS D-4, then D-2b2 and D-2a (V17 stays, unused); fetch by running Release from the earlier commit.

### R-VALIDATE outcomes

The orchestrator reads D-3b's report with the owner. Met: D-2b2 proceeds. Not met, or a Q3 change: the orchestrator inserts **D-2a4** after R-VALIDATE and before D-2b2 (not in the DAG until needed): the thresholds, removal of step 4, or the Q3 (B) range step, with its LLD, decision record and requirement edits, a rerun of the D-3 harness and R-VALIDATE recorded again. The R-VALIDATE record goes into the progress log of the first PR after it (D-2a4, else D-2b2).

**Stop variant of the close-out.** If R-VALIDATE ends in "stop": D-2b1 may stay merged (unwired); D-2b2, D-4, R-RECOMPUTE, R-GATE and W-1/W-2 are not built. D-5, F-2 and W-2 become close-outs of a stopped feature: each plan moves to `docs/plans/completed/` with the outcome, the status file says so, and `tech-debt.md` gets entries: version 2 `CLEAN`/`DEFAULT` records stay live (D-2a2) and older records stay version 1 until a recompute; reported trades are stored and unused; the fetch `daily-icdm` schedule keeps running (or the owner releases it off); no basis in the API; dirty-quoted bonds keep double-counted interest. W-2 is replaced by a docs-only web close-out.

### Owner decisions at G3 (2026-12-22)

The owner approved G3 on 2026-12-22 with the recommended answers:

- **Q-B, deploy per merge.** Every DPS and web merge deploys, as in the merge procedure above (no `[skip ci]`).
- **Q-C, when D-2a2 merges.** D-2a2 and D-2a3 are **held until R-FETCH is done**, so the window of version 2 records on `CLEAN`/`DEFAULT` before D-2b2 and R-RECOMPUTE is short. D-2a1 may merge earlier (no call site).
- **R-FETCH waits for the dataset filter**, from D-1c or from bond-page-data's D-3a (D-1c skipped if D-3a shipped it); it does not go ahead before it.

### dag.py warnings

- R-DATA-1, R-DATA-2, R-ICDM-BACKFILL, R-FETCH, R-VALIDATE, R-RECOMPUTE, R-GATE (release tasks): intended; the orchestrator stops and asks the owner.
- Stacks starting with a release task (bottom task not a design task): owner-only one-task stacks, no PR.
- D-1c is created `blocked` (waits for bond-page-data's D-3a; the orchestrator unblocks it or skips it).
- Stacks S-DPS-DB, S-DPS-ICDM, S-DPS-REPROCESS, S-DPS-YIELD, S-DPS-VAL, S-DPS-REVIEW, S-DPS-READ, S-DPS-CLOSE, S-FETCH, S-FETCH-CLOSE and S-WEB (bottom task not a design task): short stacks that branch from `main` after their repository's design PR (D-0, F-0, W-0) has merged, which each depends on directly or through its dependencies; this replaces one tall stack, because every merge in DPS and the web deploys and each PR rebases onto `main` anyway.
- The design branches are named after the tasks: `docs/yield-price-basis` (D-0), `docs/yield-price-basis-fetch` (F-0), `docs/yield-price-basis-web` (W-0); pushed as PRs #151 (D-0, data-processing-service), #33 (F-0, data-fetch-service) and #58 (W-0, bond-screener-web).

## Progress log

- 2026-12-22: requirement approved at G1. Design written (HLD, LLD section 26, decisions 0027–0029, fetch decision 0006, web decision 0019).
- 2026-12-22: design review round 1 (changes needed). Revised: the `icdm` footer rule; the pair check without a version clause; the reprocess selection by dataset (LLD 25.2); the price-path inference (trend term, boundary required, two-standard-error interval, agreement with votes: on the 46 stored days it decides 2 of 808 bonds and changes none back, against 15 decided and 21 changed under the first rule); building days only; validation population (c) with holdout; a basis change recomputes every stored summary; job counts; cost measured in D-2a; failure injection in I-CSV-11; rollback order; superseded parts of the bond-yield HLD; web texts. Rebased onto `bond-page-data`'s D-0.
- 2026-12-22: design review round 2 (changes needed). Revised: R-VALIDATE before D-2b with a pass mark for step 4; the range step always counted by D-3; Q3 as three options, (C) recommended; I-DB-01 sixteen tables; inference counts recounted with the rule's day filter (LLD 26.4); V17's merge condition; the harness outside CI; stored `fgroup` files in R-DATA; R-ICDM-BACKFILL before D-2b.
- 2026-12-22: design review round 3. Revised: R-ICDM-BACKFILL a hard predecessor of D-3, R-DATA part 2 for the backfill runs' `icdm` files, D-3 reports `INE027E07AL1`'s votes (Q3 (C) decidable before D-2b); the stored-day breakdown (149 `ACCRETED` by step 2, 2 by step 4, 657 `CLEAN`/`DEFAULT`); a Q3 (B) goes into D-2b; D-2a's version 2 records stay live on a stop.
- 2026-12-22: G2 approved by the owner after design review round 4 (clean). Q1 population (c), Q2 refined cumulative rule and Q3 (C) decide after the backfill were answered as recommended.
- 2026-12-22: task DAG written (`yield-price-basis/tasks.json` in data-processing-service; 25 tasks; G3 pending); merge triggers and procedure recorded.
- 2026-12-22: G3 critic round 1 addressed: D-1c, D-3b added; test and fixture splits, I-YLD-07 split between D-2a3 and D-2b1, R-RECOMPUTE before D-4, merge conditions, R-VALIDATE outcomes and stop variant, open owner choices Q-B and Q-C; task DAG now 27 tasks.
- 2026-12-22: G3 critic round 2 addressed: D-1c created blocked (skip path: merged with D-3a's PR URL); the fit-cap fallback applies in D-2a3 if its own run misses and in D-2b1 only if its own run misses; backfill end wording and design branch names aligned.
- 2026-12-23: D-2a3 I-YLD-07 (development machine, 10 vCPUs arm64, PostgreSQL limited to 2 CPUs and 1 GiB): the gated 450-bond file run with the history read of 450 x 250 days and a decision per bond took a median of 9,250 ms scaled with every day computed through `AccrualTimeline`, and **2,298 ms scaled with the run reuse of LLD 26.4** (passes 2,347 / 2,289 / 2,298 ms), within the 3 s gate; the 250-summary recompute 916 ms (1.5 s gate). The 120-point fallback is not applied and the 4 s gate is not needed. Decider fixtures: `INE020B07GX4` `DIRTY`/`INFERRED` (β 1.0091, σβ 0.0504, 12 points), `INE549K07EQ2` `CLEAN`/`INFERRED` (β 0.0728, σβ 0.1057, 8 points), `INE229U07186` `CLEAN`/`SOURCE` (2 : 0), `INE733E07JI1` `CLEAN`/`DEFAULT` (known wrong value), `INE964R07192` `CLEAN`/`DEFAULT`.
- 2026-12-23: D-2a3 I-YLD-07 on GitHub's 4-vCPU runner (run 51339751572): median 3,438 ms scaled for the 450-bond file (passes 3,465, 3,438, 3,223), missing 3 s; under the owner's conditional amendment the file gate is now 4 s (LLD 24.6 and 26.6, I-YLD-07, AGENTS.md, requirement Performance); the 250-summary run measured 1,345 ms, within 1.5 s.
- 2026-12-22: G3 approved by the owner with the recommended answers (every DPS and web merge deploys; D-2a2 and D-2a3 held until R-FETCH is done; R-FETCH waits for the dataset filter from D-1c or D-3a). Stale G2-pending status text corrected.
- 2026-12-23: D-2a3 I-YLD-07 with per-day decisions: median 9,250 ms scaled against 3 s. Owner chose option A (run reuse, LLD 26.4); median with the reuse alone: pending (resolved 2026-12-23, see below). History read measured 132 ms scaled. If it misses 3 s, the file gate becomes 4 s (requirement Performance, conditional amendment), decided before D-2a3 merges; above 4 s D-2a3 stops for the owner; the 120-day fit cap (LLD 26.6) stays an unapplied fallback needing its own owner acceptance. Decider fixtures `INE020B07GX4`, `INE549K07EQ2`, `INE229U07186`, `INE733E07JI1`, `INE964R07192` (`INE532F07GZ4`, `INE787H07420`, `INE423A07534` have no NSDL files).
- 2026-12-23: D-2b1 I-YLD-07 (development machine, 10 vCPUs arm64, PostgreSQL limited to 2 CPUs and 1 GiB): the gated 250-summary recompute with the bond's review first took a median of **936 ms scaled** (passes 948, 929, 936 ms) against 1.5 s; one basis change (a review recomputing all 250 summaries, ungated) cost 919 and 923 ms scaled; the 450-bond file run, unchanged by D-2b1, 2,443 ms scaled (passes 2,470, 2,443, 2,436) against 4 s. The 120-day fit cap is not applied. The runner's figures follow from `load.yml` on the PR.
- 2026-12-23: D-3 harness first run (`make test-validation`, inputs from R-DATA-1-20261222 and R-DATA-2-20261223; 878 bonds, 6,056 fgroup days, 798 in both files): population (c) 199 days, version 2 median 16.62 bp, 63.5% within 25 bp (version 1 convention 17.58 bp, 62.1%): **target missed**. Basis agreement on (c) 53.3%. Holdout: 12 `SOURCE` decisions, 0 agree, 0 disagree, 12 undecided. Votes (a ≥ 1.0): 119 days, 23 clean, 55 dirty, 41 none. Population (a) 63.17 bp, 24.9%. Steps: 1: 196, 2: 153, 3: 12 (4 clean, 8 dirty), 4: 2, 5: 515. Range step would decide 21 bonds `DIRTY`, 0 contradicted by a `SOURCE` decision. `INE027E07AL1`: no `icdm` row on any of its 12 days, 0 votes, `CLEAN`/`DEFAULT` (step 5); the range step would decide it `DIRTY` (XIRR on clean −8.37%, on dirty 9.01%). Full report in `src/test/resources/fixtures/yield/price-basis/README.md`. For R-VALIDATE.
- 2026-12-24: **R-VALIDATE** (owner): target missed on D-3's report (population (c) 16.62 bp, 63.5% within 25 bp; version 1 convention 17.58 bp, 62.1%; reviewer-verified). Evidence: best basis per day 8.71 bp / 81.3%; nearest-price basis 9.73 bp / 79.3%; the |a| ≥ 1 subset 24.07 bp / 54.8%; the XIRR at BSE's own weighted price `w` matches BSE within 0.51 bp median, so the residual is mostly the `fgroup` close against `w`, not the basis. Owner chose option 1: relax AC-8 to median ≤ 20 bp and ≥ 60% within 25 bp on population (c); add the Q3 (B) range step; keep step 4 (holdout: no disagreement with a `SOURCE` decision). Decision 0030; task D-2a4 inserted before D-2b2.
- 2026-12-24: D-2a4 harness rerun (`make test-validation`, `inputs.csv` re-extracted from R-DATA-1-20261222 and R-DATA-2-20261223, byte-identical): population (c) 199 days, version 2 median **16.66 bp, 63.7%** within 25 bp: **target met** (median ≤ 20 bp, ≥ 60%). Steps: 1: 196, 2: 153, 3: 12 (4 clean, 8 dirty), 4: 2, 5 (range): **19** `DIRTY`/`INFERRED`, 6 (default): 496. 21 bonds meet the range conditions; the other 2 are already `DIRTY`/`SOURCE`; 0 contradicted by a `SOURCE` decision. Holdout (now steps 2, 4 and 5): 12 `SOURCE` decisions, 2 agree (both by step 5), 0 disagree, 10 undecided. `INE027E07AL1`: `DIRTY`/`INFERRED` by step 5 (XIRR on dirty 9.01%), so AC-5 holds. Population (a) 63.09 bp, 25.0%. I-YLD-07 (development machine): bhavcopy file run median 2,245 ms scaled (gate 4 s), recompute with the review 906 ms (gate 1.5 s). The owner's 10-bond spot check remains for R-VALIDATE's record before D-2b2 merges.
- 2026-12-24: **D-2a5** (owner decision after a BSE-data spot check of 4 of the 10 spot-check bonds via `icdm`: `INE027E07AL1` matches `DIRTY`, BSE 8.3–8.9% against ours 9.0%; `INE121A07RO8` near, 9.0% against 7.5%; `INE027E07BC8`, 10.1% against 20.4%, and `INE549K07EE8`, 9.5% against −3.4%, have a bad close): step 5 also requires `|XIRR on DIRTY − coupon rate| ≤ 0.03`, inclusive; no coupon rate, no step 5. The coupon rate (`coupon_rate_value` ÷ 100) is now a `YieldInputs` field read by the existing `SECURITY_DATES` query, used only by the decider. Decision 0030 amended; LLD 24.1, 26.4 step 5, 26.10 item 7. Harness rerun (`inputs.csv` re-extracted with a `coupon` column on `B` rows, every other value byte-identical): population (c) **16.62 bp, 63.5%** within 25 bp (192 of 199 compared): **target met**. Steps: 1: 196, 2: 153, 3: 12, 4: 2, 5: **7**, 6: 508. Of the 19 bonds step 5 decided, 7 remain (`INE027E07AL1`, `INE121A07RO8`, `INE148I07WE5`, `INE530L07954`, `INE549K07FC9`, `INE549K08210`, `INE859C07220`); 12 are excluded by the coupon condition (`INE027E07BC8`, `INE039A09OA4`, `INE039A09OM9`, `INE148I07LC2`, `INE148I07RN6`, `INE148I07VW9`, `INE413U07277`, `INE477L07AO7`, `INE530L07AF1`, `INE532F07GO8`, `INE549K07BS4`, `INE549K07EE8`), now `CLEAN`/`DEFAULT`. `INE027E07AL1` stays `DIRTY`/`INFERRED` (AC-5 holds). Holdout: 2 agree, 0 disagree, 10 undecided. I-YLD-07 (development machine): bhavcopy file run median 2,397 ms scaled (gate 4 s), recompute with the review 929 ms (gate 1.5 s).
- 2026-12-24: D-2b2 I-YLD-07 with the wiring (development machine, 10 vCPUs arm64, PostgreSQL limited to 2 CPUs and 1 GiB): the gated 450-bond file run, now `RecordBondYields` reviewing and computing on the decisions, median **2,319 ms scaled** (passes 2,319 / 2,259 / 2,339 ms) against 4 s; the 250-summary NSDL recompute with its review median **925 ms** (918 / 935 / 925 ms) against 1.5 s; one basis change 903 and 891 ms scaled (ungated). Rerun after the rebase onto D-2a5 (a40aad5): file run median 2,273 ms, recompute 924 ms, basis changes 907 and 910 ms scaled. Preconditions for D-2b2's merge as recorded above: both earlier I-YLD-07 results (D-2a3, D-2b1) and R-VALIDATE (2026-12-24), its spot check recorded below.
- 2026-12-24: **R-VALIDATE spot check** (owner delegated it to the orchestrator on 2026-12-24): all 10 spot-check bonds are dirty-quoted. For the 4 with BSE `icdm` yields: `INE027E07AL1` BSE 8.3-8.9% against ours 9.0% on `DIRTY`; `INE121A07RO8` BSE 9.0% against 7.5%; `INE027E07BC8` BSE 10.1% against 20.4% (bad close); `INE549K07EE8` BSE 9.5% against -3.4% (bad close). For the other 6 the `fgroup` close is about face value plus accrued interest (for example `INE549K07FC9` 1,088 against 1,089; `INE148I07RN6` 1,090 against 1,094), most within days of maturity. Outcome: the owner's D-2a5 coupon condition on step 5 (dirty XIRR within 0.03 of the coupon rate, a non-zero coupon); step 5 now decides 7 bonds.
- 2026-12-24: **R-VALIDATE spot check accepted by the owner** ("lets go ahead", 2026-12-24, after PR #171's review flagged that the record above is the orchestrator's check from BSE's stored files, 4 bonds yield-against-yield from `icdm` and 6 by price, not a check of 10 yields on bseindia.com): the owner accepts it as R-VALIDATE's spot check, and accepts `INE121A07RO8`'s difference (BSE 9.0% from October `icdm` trades, ours 7.5% `DIRTY`/`INFERRED` from the 9 November close, coupon 8.5%) as a known difference (tech-debt). R-VALIDATE is complete; D-2b2 may merge.
