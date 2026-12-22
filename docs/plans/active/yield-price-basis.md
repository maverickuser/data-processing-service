# Yield price basis

Status: design proposed for G2 (written 2026-12-22, on `main` at `a67a76d`; rebase onto `bond-page-data`'s D-0 before it merges).

Goal: data-processing-service ingests BSE's reported trades (`icdm`), decides for each bond whether its BSE close includes accrued interest (`CLEAN`, `DIRTY`, `ACCRETED`; source `SOURCE`, `INFERRED`, `DEFAULT`), computes all three yields on that basis with a corrected cumulative rule (calculation version 2), stores the basis on every record, recomputes a bond whose basis changes, and sends the basis in the read API; data-fetch-service delivers the `icdm` member; bond-screener-web shows one line for a non-clean basis. Decision records: [0027](../../decisions/0027-bse-reported-trades-dataset.md), [0028](../../decisions/0028-bond-price-basis.md) and [0029](../../decisions/0029-yield-calculation-version-2.md).

- Requirement (authoritative for scope): [requirement.md](yield-price-basis/requirement.md), G1 approved 2026-12-22
- High-level design (authoritative across repositories): [yield-price-basis-hld.md](../../specs/yield-price-basis-hld.md), on GitHub at <https://github.com/maverickuser/data-processing-service/blob/main/docs/specs/yield-price-basis-hld.md>
- This service's design: [LLD](../../specs/structured-file-processing-lld.md) section 26, and sections 2.1, 17.1, 17.3, 20.12, 22.1, 23.5, 23.8 and 24.1 to 24.11; test cases U-YLD-17 to U-YLD-26, U-CSV-15, U-CON-07, U-ADM-10, U-SCR-41, I-YLD-09 to I-YLD-13, I-CSV-11, I-ADM-09, I-DB-09, I-READ-13 in [testing-strategy.md](../../engineering/testing-strategy.md)
- Fetch plan: <https://github.com/maverickuser/data-fetch-service/blob/main/docs/plans/active/yield-price-basis.md> (decision 0006)
- Webapp plan: <https://github.com/maverickuser/bond-screener-web/blob/main/docs/plans/active/yield-price-basis.md> (decision 0019)
- Depends on `bond-page-data` (G2 approved 2026-12-22, not yet merged): its decisions 0022–0026, LLD section 25, V16 and read OpenAPI 1.9.0 come first, and its task D-2 replaces the bhavcopy fixture `BSE_fgroup01012026.csv` with the real header (this feature does not touch the bhavcopy contract).

## Gates

| Gate | What is approved | State |
|---|---|---|
| G1 | Requirement | approved 2026-12-22 |
| G2 | HLD, LLD sections, decision records 0027–0029 (and fetch 0006, web 0019), test IDs, plans | pending; open questions below |
| G3 | Task DAG and stack layout (after it, merges proceed without per-merge approval) | pending |

## Open questions (must be answered before G2)

- **Q1 — Validation population (AC-8).** AC-8 compares the version 2 XIRR on the `fgroup` close with BSE's weighted average yield. Those are different trades: on the two local days the price gap alone, with the basis applied, puts an estimated median of 44–50 bp between the two yields and about a third within 25 bp (annual bullet approximation; the harness will measure it exactly), while on the bonds whose close is within 0.25 per ₹100 of BSE's price on the decided basis the median is 6–12 bp. Should the owner's target (median ≤ 10 bp, ≥ 80% within 25 bp) apply (a) to every bond in both files, as written, or (b) to the bonds whose close is within 0.25 per ₹100 of BSE's price on the decided basis, with (a) reported beside it? Recommended: (b).
- **Q2 — Cumulative rule (AC-4).** Read literally, "every interest payment due after settlement falls on the final redemption date" also holds for a regular coupon bond in its final period, which would then accrue nothing and show about double its yield in its last year. The design treats a bond as cumulative only when its final interest period is not a regular one: no earlier coupon date, or the latest one more than 375 days before the final date, or a final interest above 50% a year of the remaining principal (decision 0029, LLD 24.3 step 3). `INE039A09OG1` is cumulative under it either way its stale entry is dated. Confirm this rule? Recommended: yes.
- **Q3 — AC-5's bond.** `INE027E07AL1` is in neither local `icdm` file, and its stored history may not span an ex-date, so the evidence may leave it `CLEAN`/`DEFAULT`. Read AC-5 as "on the `DIRTY` basis its XIRR is about 9.0%" (U-YLD-19), with its decided basis reported by U-YLD-06 and the harness? Recommended: yes.

## Scope in this repository

In merge order (HLD section 8). Each merge to `main` deploys; each PR is safe to deploy on its own.

1. **D-0 Design documents** (`docs/yield-price-basis`): HLD, LLD section 26 and the section edits, decisions 0027–0029, decision 0021's status line, test IDs, tech debt, this plan. Merges after `bond-page-data`'s D-0.
2. **D-1a V17**: `security_reported_trade_summaries`, `security_price_bases`, `security_yields.price_basis` and `price_basis_source` with the pair check, grants. I-DB-09; I-DB-01, I-YLD-08 extended. After `bond-page-data`'s D-1a (V16).
3. **D-1b Reported-trades dataset**: contracts `bse-icdm-csv-v1` and `bse-icdm-mapping-v1` (added to `check_contracts.rb`), `slashDateToDash`, `InputRules.BSE_ICDM_TRADES`, `ReportedTradesHandler`, `PublishReportedTrades` with `JdbcReportedTradeRepository` (no review yet: `PriceBasisReviewer` is a no-op bean until D-2b), submission OpenAPI 1.1.0, fixture `BSE_icdm01102026.csv`, AGENTS.md (purpose, six contracts). U-CSV-15, U-CON-07, U-ADM-10, I-CSV-11, I-ADM-09. No existing contract changes, so no queue condition.
4. **D-2a Calculation version 2 domain**: `AccrualTimeline`, the cumulative rule, `PriceBasisDecision`, `BasisEvidenceDay`, `PriceBasisDecider`, `BondYieldCalculator.calculate(prices, inputs, decision)` and `VERSION` 2; `RecordBondYields` and `RecomputeBondYields` pass `CLEAN`/`DEFAULT` until D-2b; golden and real-bond fixtures. U-YLD-17 to U-YLD-22; U-YLD-04 to U-YLD-06 extended. Touches `bondyield/**`, so `load.yml` runs I-YLD-07.
5. **D-3 Validation harness**: `fixtures/yield/price-basis/` (`extract_inputs.py`, `inputs.csv`, README with the results) and `PriceBasisValidationTest`. U-YLD-26. Needs R-DATA and the answer to Q1.
6. **D-2b Review in every write path**: `BondYieldInputs.evidenceFor`, `BondPriceBases` and their JDBC adapters, `ReviewPriceBases`, `ReviewReportedTradeBases` (replaces the no-op), the bhavcopy, NSDL and recompute wiring, `PriceBasisCounts`, logs and `YieldPriceBasis`, I-YLD-07's history and flip runs. U-YLD-23 to U-YLD-25, I-YLD-09 to I-YLD-13. Split into a stack if over 400 production lines (ports and adapters first, wiring second).
7. **D-4 Read OpenAPI 1.10.0**: `PriceBasis` and `PriceBasisSource` in `screener.domain`, the details read and response, the OpenAPI (YAML and JSON). U-SCR-41, I-READ-13; I-SCR and smoke unchanged. After `bond-page-data`'s D-4b3 (1.9.0).
8. **D-5 Close**: after the web's W-2 and the fetch's F-2, move this plan and its requirement to `docs/plans/completed/`, update `implementation-status.md` and `tech-debt.md`.

Owner steps (agents never run them):

- **R-FETCH**: run the fetch service's Release (`release.yml`, package, plan, apply) after its F-1 merges; check the next weekday's 20:05 IST `daily-icdm` run completed and its job here is `COMPLETED`.
- **R-ICDM-BACKFILL**: one `daily-icdm` run per weekday from 2026-10-13 to the day before R-FETCH, one at a time (fetch runbook, "Backfill past days of a dataset"); a holiday's run fails with `SOURCE_NOT_FOUND`, which is expected.
- **R-DATA** (before 2027-01-18, when the 2026-12-20 artifacts expire): read-only copies, into a new empty folder, of the fetch artifact bucket's `runs/*/downloads/debt-bhavcopy/*/DEBTBHAVCOPY*.zip` (the bucket is the fetch Terraform output `artifact_bucket`) and of the `coupon-details` and `instrument-details` JSON of the ISINs in both `fgroup` and `icdm`; `unzip -l` one archive to confirm it holds `icdm` (the calibration README says the archives hold `fgroup` only; the 2026-12-20 listing shows whole archives of 27–32 KB, the size of the 21 September archive that holds all three members).
- **R-VALIDATE**: read D-3's results and spot-check 10 bonds' yields on BSE's site; record both in the progress log below.
- **R-RECOMPUTE**: Actions, "Recompute yields" on `main` (LLD 24.8), after D-2b is deployed, R-VALIDATE is recorded and R-ICDM-BACKFILL is done; record the answer's counts.
- **R-GATE**: D-4 deployed, smoke green, R-RECOMPUTE done, and a live `GET https://bonds.kagent.app/v1/screener/bonds/{isin}` answers `yieldToMaturity.priceBasis`. Then the webapp's W-1 may merge.

## Cross-branch items

| Item | Owner | Needed by | State |
|---|---|---|---|
| Decisions 0022–0026, LLD section 25 on `main` | `bond-page-data` D-0 | this D-0 | open |
| V16 on `main` | `bond-page-data` D-1a | D-1a | open |
| Read OpenAPI 1.9.0 on `main`; web resync to 1.9.0 | `bond-page-data` D-4b3, W-1 | D-4, web W-1 | open |
| Real-header bhavcopy fixture | `bond-page-data` D-2 | none (the requirement's fixture conflict is settled there) | open |

## PRs

| Task | Branch | PR | State |
|---|---|---|---|

## Task DAG

Placeholder: generated from `yield-price-basis/tasks.json` by `dag.py mermaid` and `dag.py waves` after G2.

## Progress log

- 2026-12-22: requirement approved at G1. Design written (HLD, LLD section 26, decisions 0027–0029, fetch decision 0006, web decision 0019); open questions Q1–Q3 raised for G2.
