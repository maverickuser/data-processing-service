# Yield price basis

Status: design proposed for G2 (written 2026-12-22, revised after design review round 1; rebased onto `main` at `53f78c0`, `bond-page-data`'s D-0 merged).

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
| G2 | HLD, LLD sections, decision records 0027–0029 and the 0026 amendment (and fetch 0006, web 0019), test IDs, plans, the answers below | pending |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | pending |

## Open questions and proposed owner decisions (answered at G2)

- **Q1 — Validation population (AC-8). Proposed: population (c).** AC-8 compares the version 2 XIRR on the `fgroup` close with BSE's weighted average yield, which are different trades. The target (median ≤ 10 bp, ≥ 80% within 25 bp) is asserted on **(c)**: every bond and day in both files whose close is within 0.25 per ₹100 of BSE's price or of BSE's price plus the exact accrued interest, whatever basis was decided, so the population does not depend on the decision under test. Reported beside it: the share of (c) whose decided basis is the nearer price; an inference holdout (each `SOURCE` bond decided again without its reported prices, steps 2 and 4 only); the vote distribution with exact accrued interest from NSDL schedules; population (a), the whole overlap. This is checked in R-VALIDATE, before D-2b merges. **If the target is missed**, D-2b does not merge and the owner decides: change thresholds (free until D-2b), remove step 4, change the population or target (a requirement change), or stop. None of these figures has been computed yet; D-3 computes them.
- **Q2 — Cumulative rule (AC-4). Proposed: keep the refined rule.** Read literally, "every interest payment due after settlement falls on the final redemption date" also holds for a regular coupon bond in its final period, which would then accrue nothing and show about double its yield in its last year. A bond is cumulative only when its final interest period is not a regular one: no earlier coupon date, or the latest one more than 375 days before the final date, or a final interest above 50% a year of the remaining principal (decision 0029, LLD 24.3 step 3). `INE039A09OG1` is cumulative under it either way its stale entry is dated. The design review agrees.
- **Q3 — AC-5's bond `INE027E07AL1`.** Approved AC-5 reads "gives an XIRR of about 9.0% on its decided basis". The bond is in neither local `icdm` file, and the price-path fit does not decide it on the stored days (its points do not cross a coupon boundary), so today the rule leaves it `CLEAN`/`DEFAULT`, where it shows "Unusual price". Three options:
  - **(A) Amend AC-5** to "on the `DIRTY` basis its XIRR is about 9.0%" (U-YLD-19) and accept that the bond may stay hidden as `OUT_OF_RANGE`. This is a change to the approved requirement's wording.
  - **(B) Add a range step** (a requirement change): `DIRTY`/`INFERRED` when, at the bond's latest building day, the XIRR on the `CLEAN` basis is out of range, the XIRR on the `DIRTY` basis is in range, `a ≥ 1.0` per ₹100, and no reported-price vote opposes. Risks: a wrong price that happens to fall in range on `DIRTY` (a stale close, a distressed bond, a single odd lot) is labelled dirty and shown with a plausible yield instead of being hidden; the basis becomes coupled to the yield range; it can change when a later price moves the clean yield back in range. Decided before D-2b and implemented in D-2a or D-2b; it ships only if D-3 shows no `SOURCE` decision contradicting it.
  - **(C) Defer the choice (recommended).** R-ICDM-BACKFILL fetches `icdm` for the bond's 12 trading days of 13 October to 18 December, where its accrued interest is about 4.5 to 6 per ₹100, far above the 1.0 minimum for a vote. If the backfilled `icdm` gives it 2 or more votes, AC-5 holds as written (`DIRTY`/`SOURCE` if the votes say dirty). Otherwise the owner chooses (A) or (B) before D-2b, from D-3's report, which always counts the bonds the range step would decide and how many of them a `SOURCE` decision contradicts (LLD 26.10, item 7).
- **Recorded: rollout order.** Data-processing-service before the fetch service (HLD section 8), against the requirement's "fetch first": the fetch service treats this service's `400` for an unknown dataset as terminal (verified by the design review).
- **Recorded: the silent default.** A `CLEAN`/`DEFAULT` bond shows no line (AC-10). Alternative for the owner: a neutral line for `DEFAULT` ("We could not check whether BSE's price includes interest"). Not adopted.

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys; each PR is safe to deploy on its own.

1. **D-0 Design documents** (`docs/yield-price-basis`): HLD, LLD section 26 and the section edits (5.1 footer rule, 20.3 counts, 23.5 reader row, 24.7 idempotency, 25.2 amendment), decisions 0027–0029, the status lines of 0021 and 0026, `bond-yield-hld.md`'s superseded parts, test IDs, tech debt, this plan.
2. **D-1a V17** (merge condition, the owner confirms: no NSDL, BSE or reported-trades job queued or processing, not between 20:00 IST and that day's bhavcopy processing, and no `recompute-yields` or `reprocess-sources` run; V17 takes `security_yields`' exclusive lock for its checks and adds foreign keys to `securities`, LLD 26.2): `security_reported_trade_summaries`, `security_price_bases` (with `inferred_slope_error`), `security_yields.price_basis` and `price_basis_source` with the pair check (no version clause), grants. I-DB-09; I-DB-01 (sixteen tables), I-YLD-08 extended. After `bond-page-data`'s D-1a (V16).
3. **D-1b Reported-trades dataset**: contracts `bse-icdm-csv-v1` and `bse-icdm-mapping-v1` (added to `check_contracts.rb`), the contract key `file.footer` and `CsvFileReader`'s `bseNote` rule, `slashDateToDash`, `InputRules.BSE_ICDM_TRADES`, `JobCounts` for the URN, `ReportedTradesHandler`, `PublishReportedTrades` with `JdbcReportedTradeRepository` (no review yet: `PriceBasisReviewer` is a no-op bean until D-2b), submission OpenAPI 1.1.0, fixture `BSE_icdm01102026.csv` with its real tail, AGENTS.md (purpose, six contracts). If `bond-page-data`'s D-3a has merged by then without the dataset filter of LLD 25.2, this PR adds it with U-ADM-07 and I-ADM-08 extended (otherwise D-3a implements it from the amended LLD). U-CSV-15, U-CON-07, U-ADM-10, I-CSV-11 (failure injection included), I-ADM-09. No existing contract changes, so no queue condition.
4. **D-2a Calculation version 2 domain and cost**: `AccrualTimeline` (`buildsAt`), the cumulative rule, `PriceBasisDecision`, `BasisEvidenceDay`, `PriceBasisDecider` (26.4 as revised), `BondYieldCalculator.calculate(prices, inputs, decision)` and `VERSION` 2; `RecordBondYields` and `RecomputeBondYields` pass `CLEAN`/`DEFAULT` until D-2b; `BondYieldInputs.evidenceFor` and its JDBC adapter, not called by any write; I-YLD-07 runs the history read and the decisions in its gated file run. Golden and real-bond fixtures. U-YLD-17 to U-YLD-22; U-YLD-04 to U-YLD-06 extended. Touches `bondyield/**`, so `load.yml` runs. **Record I-YLD-07's result in the progress log before D-2b**; if it misses the gate, apply the fallback of LLD 26.6 (fit at most 120 days) in D-2a.
5. **D-3 Validation harness**: `fixtures/yield/price-basis/` (`extract_inputs.py`, reading archives and stored `fgroup` files, `inputs.csv`, README with the results) and `PriceBasisValidationTest`, excluded from `make test-unit` and CI and run by its own `make` target added here (and listed in AGENTS.md), reporting LLD 26.10 items 1 to 7 (item 7: the range step's would-be decisions, always). U-YLD-26. Needs R-DATA and Q1. The results are recorded here, before D-2b: a threshold change, or removing step 4, happens at no version cost.
6. **D-2b Review in every write path** (after R-VALIDATE is met; R-ICDM-BACKFILL finished first is recommended, so the first decisions are `NEW` and recompute nothing): `BondPriceBases` and its adapter, `ReviewPriceBases` (a basis change recomputes every stored summary), `ReviewReportedTradeBases` (replaces the no-op), the bhavcopy, NSDL and recompute wiring, `PriceBasisCounts`, logs and `YieldPriceBasis`, I-YLD-07's basis-change run. U-YLD-23 to U-YLD-25, I-YLD-09 to I-YLD-13. Split into a stack if over 400 production lines (ports and adapters first, wiring second). From this merge the thresholds are frozen (a change is a new calculation version).
7. **D-4 Read OpenAPI 1.10.0**: `PriceBasis` and `PriceBasisSource` in `screener.domain`, the details read and response, the OpenAPI (YAML and JSON). U-SCR-41, I-READ-13; I-SCR and smoke unchanged. After `bond-page-data`'s D-4b3 (1.9.0).
8. **D-5 Close**: after the web's W-2 and the fetch's F-2, move this plan and its requirement to `docs/plans/completed/`, update `implementation-status.md` and `tech-debt.md`.

Owner steps (agents never run them):

- **R-FETCH**: run the fetch service's Release (`release.yml`, package, plan, apply) after its F-1 merges and once the reprocess dataset filter of LLD 25.2 is on `main`; check the next weekday's 20:05 IST `daily-icdm` run completed and its job here is `COMPLETED`.
- **R-ICDM-BACKFILL**: one `daily-icdm` run per weekday from the earliest BSE trade date this service stores (`pending`: the owner reads it before starting, for example from the oldest bhavcopy job) to the day before R-FETCH, one at a time (fetch runbook, "Backfill past days of a dataset"); a holiday's run fails with `SOURCE_NOT_FOUND`, which is expected. Recommended to finish before D-2b merges: until then the reviewer is a no-op, so the reported trades are only stored, and D-2b's first decisions are `NEW` and recompute nothing. It also settles Q3 (C).
- **R-DATA** (before 2027-01-18, when the 2026-12-20 artifacts expire): read-only copies, into a new empty folder, of the fetch artifact bucket's `runs/*/downloads/debt-bhavcopy/*/DEBTBHAVCOPY*.zip` and the stored `fgroup` files `runs/*/raw/debt-bhavcopy/*/BSE_fgroup*.csv` of every stored day (the bucket is the fetch Terraform output `artifact_bucket`) and of the `coupon-details` and `instrument-details` JSON of the ISINs in both `fgroup` and `icdm`; `unzip -l` one archive to confirm it holds `icdm` (the calibration README says the archives hold `fgroup` only; the 2026-12-20 listing shows whole archives of 25.5–33.4 KB, the size range of the 21 September archive that holds all three members).
- **R-VALIDATE** (before D-2b merges): read D-3's report and record in the progress log: the target on population (c) met; the holdout's pass mark (step 4 is kept only with no disagreement with a `SOURCE` decision; with fewer than about 5 holdout decisions the owner decides whether to keep it); a spot check of 10 bonds' yields against BSE's site (the harness's version 2 yields may be used); the Q3 choice if not (C). On a miss: change the thresholds, remove step 4, or stop, all before D-2b.
- **R-RECOMPUTE**: Actions, "Recompute yields" on `main` (LLD 24.8), after D-2b is deployed and R-ICDM-BACKFILL is done; record the answer's counts. It must follow D-2b closely: from D-2a to here new records are version 2 on `CLEAN`/`DEFAULT`.
- **R-GATE**: D-4 deployed, smoke green, R-RECOMPUTE done, and a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` answers `yieldToMaturity.priceBasis`. Then the webapp's W-1 may merge.

## Cross-branch items

| Item | Owner | Needed by | State |
|---|---|---|---|
| Decisions 0022–0026, LLD section 25 on `main` | `bond-page-data` D-0 | this D-0 | done (`53f78c0`) |
| V16 on `main` | `bond-page-data` D-1a | D-1a | open |
| Reprocess selection reads only the selected dataset's jobs (LLD 25.2 as amended here) | `bond-page-data` D-3a, or this D-1b if D-3a merged first | R-FETCH | open |
| Read OpenAPI 1.9.0 on `main`; web resync to 1.9.0 | `bond-page-data` D-4b3, W-1 | D-4, web W-1 | open |
| Real-header bhavcopy fixture | `bond-page-data` D-2 | none (the requirement's fixture conflict is settled there) | open |

## PRs

| Task | Branch | PR | State |
|---|---|---|---|

## Task DAG

Placeholder: generated from `yield-price-basis/tasks.json` by `dag.py mermaid` and `dag.py waves` after G2. Sketch of the edges (HLD section 8):

- D-0 → D-1a → D-1b → F-1 → R-FETCH → R-ICDM-BACKFILL
- D-1a → D-2a → D-3 → R-VALIDATE → D-2b; R-DATA → D-3; D-1b → D-2b; R-ICDM-BACKFILL → D-2b (recommended)
- D-2b → R-RECOMPUTE; R-ICDM-BACKFILL → R-RECOMPUTE
- D-2b → D-4 → R-GATE → W-1 → W-2 → D-5; R-RECOMPUTE → R-GATE; R-FETCH → F-2 → D-5
- External: `bond-page-data` D-1a → D-1a; D-3a → R-FETCH; D-4b3 → D-4; W-1 (1.9.0) → W-1

## Progress log

- 2026-12-22: requirement approved at G1. Design written (HLD, LLD section 26, decisions 0027–0029, fetch decision 0006, web decision 0019).
- 2026-12-22: design review round 1 (changes needed). Revised: the `icdm` footer rule; the pair check without a version clause; the reprocess selection by dataset (LLD 25.2); the price-path inference (trend term, boundary required, two-standard-error interval, agreement with votes: on the 46 stored days it decides 2 of 808 bonds and changes none back, against 15 decided and 21 changed under the first rule); building days only; validation population (c) with holdout; a basis change recomputes every stored summary; job counts; cost measured in D-2a; failure injection in I-CSV-11; rollback order; superseded parts of the bond-yield HLD; web texts. Rebased onto `bond-page-data`'s D-0.
- 2026-12-22: design review round 2 (changes needed). Revised: R-VALIDATE before D-2b with a pass mark for step 4; the range step always counted by D-3; Q3 as three options, (C) recommended; I-DB-01 sixteen tables; inference counts recounted with the rule's day filter (LLD 26.4); V17's merge condition; the harness outside CI; stored `fgroup` files in R-DATA; R-ICDM-BACKFILL before D-2b.
