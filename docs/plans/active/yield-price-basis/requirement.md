# Requirement: yield price basis (`yield-price-basis`)

Status: approved at G1 2026-12-22. Owner answers recorded below.

## Restatement

Every yield the platform stores (XIRR, street yield, VWAP yield; decision 0021, LLD 24) treats the BSE `fgroup` close price as a clean price and adds accrued interest. Live data (2026-12-22) shows this is wrong for a minority of bonds:

- **Dirty closes.** On 21 Sep and 1 Oct 2026, the same-day comparison of `fgroup` closes with BSE's own clean prices (`icdm`, 89 ISINs a day) gave a median gap of about −0.5 per 100. So most closes are clean. About one in ten, mostly public-issue retail NCDs, sit about one accrued-interest amount above the clean price.
- **Effect of a dirty close.** For those bonds the interest is counted twice. The yield is understated, or hidden as `OUT_OF_RANGE`. For example, INE027E07AL1 gives about 9.0% when the close is treated as dirty.
- **Cumulative misclassification.** A cumulative bond with a stale past interest entry in NSDL is not recognised as cumulative, so years of built-up interest are added on top of a price that already holds them. IFCI INE039A09OG1 is an example.

The feature decides, for each bond, how its BSE close price is quoted. It then computes all three yields on the right basis, records the basis and how it was decided, recomputes history, and shows the basis on the bond page.

## Acceptance criteria

- **AC-1:** The fetch service also delivers the `icdm` member of the daily `DEBTBHAVCOPY{d}.zip`, the file it already downloads. DPS ingests it as a new dataset with its own contract, covering at least ISIN, Weighted Average Price (clean, per 100), Weighted Average Yield, LTP, face value, coupon and maturity date.
- **AC-2:** Each bond has one decided price basis: `CLEAN`, `DIRTY` (the close includes accrued interest) or `ACCRETED` (a cumulative bond; the close holds the built-up interest). The decision source is recorded as `SOURCE`, `INFERRED` or `DEFAULT`. The evidence is used in this order:
  1. a same-day `icdm` comparison: the close is near the `icdm` clean price, or near clean plus accrued;
  2. a price-path inference over the bond's stored `fgroup` history: a step of about one coupon on the record or ex-date, or a daily slope that matches the accrual rate;
  3. the yield range (plan Q3 (B), owner decision of 2026-12-24, decision 0030): `DIRTY`/`INFERRED` when, at the bond's latest building day, the XIRR on the clean basis is out of range, the XIRR on the dirty basis is in range, at least ₹1 per ₹100 has accrued, and no reported-price vote is clean;
  4. the default, `CLEAN`.
  The rule is deterministic over stored inputs. Its thresholds are set in the design.
- **AC-3:** Each yield record stores the basis and source it used. For `DIRTY`, the dirty price is the close and the clean price is the close minus accrued interest, so `dirty = clean + accrued` still holds. All three yields solve on that dirty price. The VWAP price follows the same basis.
- **AC-4:** A bond whose every interest payment due after settlement falls on its final redemption date is cumulative (`ACCRETED`). Interest entries before settlement are ignored, and the accrued interest is 0. Example: INE039A09OG1 on 2026-12-17 (close 18,199; 18,618 due 2027-02-15) gives an XIRR of about 15%, not `OUT_OF_RANGE`.
- **AC-5:** Example: INE027E07AL1 on 2026-12-17 (close 1,060.50; 9.05% annual) gives an XIRR of about 9.0% on its decided basis.
- **AC-6:** When a bond's decided basis changes, every stored yield of that bond is recomputed with the new basis, in the same transaction that changes the decision or through the existing recompute path. A rerun on the same inputs gives the same records.
- **AC-7:** `BondYieldCalculator.VERSION` becomes 2, with a decision record. After the owner runs "Recompute yields", no record keeps version 1.
- **AC-8 (validation):** for every bond present in both `fgroup` and `icdm` on the same day in the retained archives, including the two local archives of 21 Sep and 1 Oct, the v2 XIRR on the `fgroup` close is compared with BSE's Weighted Average Yield. On the like-for-like population (c) (plan Q1), the median absolute difference is at most 20 bp, and at least 60% are within 25 bp (owner decision of 2026-12-24 at R-VALIDATE, decision 0030; first approved as at most 10 bp and at least 80%, missed at 16.62 bp and 63.5%). The owner also spot-checks 10 bonds on BSE's site. The results are recorded in the PR or the plan before the owner recompute.
- **AC-9:** The read API adds `yieldToMaturity.priceBasis` and `priceBasisSource` as an additive minor version.
- **AC-10:** The web resyncs to that version. The bond page shows one short line for a non-clean basis, for example "BSE price includes accrued interest (inferred)", and the `ytm` explanation covers every basis. The browser does no arithmetic. "You pay" is unchanged.

## NFR targets

- **Performance:** the bhavcopy write path stays within the current gates, 3 s for a file and 1.5 s at the median of three warm passes (I-YLD-07). Conditional amendment (owner, 2026-12-23): if D-2a3's file run with the decider's run reuse alone misses 3 s, the file gate becomes 4 s (the 1.5 s gate is unchanged), decided before D-2a3 merges (applied: GitHub's runner measured 3,438 ms, so the file gate is 4 s); if it also misses 4 s, D-2a3 stops for the owner (LLD 26.6). The basis decision adds at most one bounded history read per file.
- **Reliability:** the basis decision and the yields are deterministic over stored inputs. The `icdm` ingest is idempotent, like the other datasets. A missing `icdm` file falls back to inference without failing the job.
- **Logging:** the existing yield logs gain counts per basis and per source. No price is logged (LLD 24.9).
- **Metrics:** a separate bounded metric per basis and source (`YieldPriceBasis`), rather than a new dimension on `YieldComputation`. No new alarm.
- **Security:** only public market data. The new dataset has its own least-privilege access, following the existing dataset pattern.
- **Compatibility:** additive migration, numbered after `bond-page-data`'s V16, so V17. Additive OpenAPI minor version after 1.9.0, so 1.10.0. Decision records after 0026. Rollback leaves the new columns unused.
- **Rollout:**
  1. Fetch service: the `icdm` member. Owner's Release.
  2. DPS: the contract and ingest, the migration, then the calculator v2, then the API field. Each merge deploys.
  3. Owner: "Recompute yields".
  4. Web resync.
- **Quality:** golden and real-bond fixtures for `CLEAN`, `DIRTY` and `ACCRETED`, including INE027E07AL1, INE039A09OG1 and INE020B07GX4 (in place of INE532F07GZ4, which has no NSDL file; amended by the owner 2026-12-23). Oracle tests stay green.

## Out of scope

- Estimated schedules from NSDL's published Excel. This is a separate feature, decided after the NSDL pull.
- `NO_CASH_FLOWS`, `INCONSISTENT_SCHEDULE` and `MISSING_FUTURE_AMOUNTS`, which are NSDL data issues.
- Part-repayment bonds trading far below face value, about 18 of the 64 `OUT_OF_RANGE` bonds. This becomes a separate data-quality item in tech debt.
- Changing "You pay".

## Owner answers (2026-12-22)

| Question | Answer |
|---|---|
| Basis source | Use `icdm` (a new extracted member and dataset; Release), then inference, defaulting to clean |
| Cumulative bonds | Fix the rule: ignore past interest entries |
| NSDL Excel schedules | A separate feature, later |
| Validation | Compare with BSE's yields (median ≤ 20 bp, ≥ 60% within 25 bp on population (c); relaxed from 10 bp and 80% on 2026-12-24), plus a 10-bond spot check |
| Which yields | All three |
| UI | A short line, plus the basis in the API |
| Granularity | Per bond, stored on every record. A changed decision recomputes the bond. One full recompute after release |
| Far below face | A separate item |

## Assumptions

- The `icdm` member is in every daily zip the fetch service downloads. The archives from 13 Oct onward may not still hold it: the calibration README says they hold `fgroup` only, which the design checks with a read-only S3 listing. Validation can use the two local archives if no others hold it.
- `icdm` covers about 420–440 ISINs a day, of which about 89 overlap `fgroup`, so inference carries most bonds.
- The 2026-12-20 calibration proved the method on `icdm` clean prices. This feature fixes the input basis, not the method.

## Conflicts to settle in design

- LLD 24.2, decision 0021 and the bond-yield HLD section 3.1 say the `fgroup` prices are clean. They are superseded in part by this feature's decision record.
- LLD 24.3 step 3 counts past coupon dates when it decides whether a bond is cumulative. AC-4 replaces that.
- The test fixture `BSE_fgroup01012026.csv` uses invented columns (`Security Name`, `Weighted Avg Price`). The real file has `sc_name` and `Maturity Date`. Fix the fixture while the contract is touched.
