# 0020 — Store a yield for every BSE summary when it is published

Date: 2026-12-20
Status: accepted (G2 approved 2026-12-21; [design](../specs/bond-yield-hld.md)). Revised in part by [0032](0032-too-close-to-maturity.md) (the reason `TOO_CLOSE_TO_MATURITY`, stored with its value)

## Context

The screener shows a bond's price but not its yield to maturity. Decision 0016 kept yield out and ruled that the screener's derived values are computed at read time only, with no table, migration or write-path precompute; LLD section 20.12 said the details carry no yield, and the U-SCR-07 guard bans the word in screener bodies. On 2026-12-20 the owner approved the bond-yield requirement at G1: the yield is computed when the bhavcopy is processed, stored with its inputs, recomputed when NSDL's cash flows change, and sent by the read API for the site to render. A yield needs an iterative solve per bond; at read time that would run about 10⁴ times an hour per execution environment inside the copy's 10-second load.

## Decision

- Supersedes, for yield only, decision 0016's "everything is computed at read time" and "yield to maturity stays out", and LLD 20.12's "no yield". The rest of decision 0016 stands.
- Migration V15 adds `securities_data.security_yields`: one record per daily market summary of `exchange_name = 'BSE'`, keyed `(isin, trade_date, exchange_name)`, holding the calculation version, settlement date, clean price, accrued interest, dirty price, VWAP price, the street yield's compounding, the XIRR, street yield and VWAP yield each with its reason, and `computed_at` (LLD 22.1).
- `PublishDailyMarketSummaries` writes the records of the file's accepted BSE summaries in its own transaction, after the summaries (LLD 8.1, 24.7). `PublishSecurityDetails` recomputes, in its transaction, the bond's records of the 12-month screener window when the request appended a cash flow or changed the allotment date, redemption date, original face value or coupon rate (LLD 13.7, 24.7).
- Every write happens under the security row's `FOR UPDATE` lock that both publications already take, so a bhavcopy job and an NSDL job for one ISIN serialise and the later one computes from both.
- A new package `bondyield` computes and stores; `publication` calls it through two ports it declares, and `screener` reads the table with its own SQL (LLD 24.1).
- A seventh Lambda function, `yield-recompute`, with no trigger and reserved concurrency 1, recomputes every stored summary, one ISIN per transaction, resumable from a returned ISIN. The owner runs it from the manual workflow `recompute-yields.yml` (LLD 24.8). It logs in as `processing_yield_recompute`, a role V15 creates with only `SELECT` on securities, summaries and cash flows, `UPDATE (updated_at)` on securities for the row lock, and `SELECT, INSERT, UPDATE` on `security_yields` (LLD 23.5).
- The screener sends the latest summary's XIRR on each list row (`ytm`, sortable by `sort=ytm`) and the full record on one bond's details (`yieldToMaturity`): read OpenAPI 1.8.0, additive (LLD 20.7, 20.12).
- **Failures** (owner, 2026-12-20: isolate per bond, alarm; this supersedes the requirement's "no alarms"). A defect in one bond's calculation stores `CALCULATION_ERROR` for that summary (sent as `null` with the reason) and the publication goes on; a database failure still fails the job and rolls everything back (LLD 24.7).
- Metric `YieldComputation` by `Trigger` and `Outcome` (`CALCULATION_ERROR` included), and `YieldComputationDuration`; logs with counts, ISINs and exception classes, never prices or messages; alarm `yield-calculation-errors` on any `CALCULATION_ERROR` (LLD 24.9).

## Consequences

- LLD sections 8.1, 13.7, 20 (route table), 20.6, 20.7, 20.9, 20.10, 20.11, 20.12, 22.1, 23.1, 23.5 and 23.8 change, and section 24 is new. Decision 0016's status line names this record.
- No processing contract changes, so no job needs a rerun and each release can deploy at any time. V15 is additive; the previous release ignores the table.
- Before the recompute run, bonds without a record answer `null` with reason `NOT_YET_COMPUTED`.
- The U-SCR-07 guard's ban on "yield" is replaced by tests of the new properties (U-SCR-29 to U-SCR-31).
- Tests: U-YLD-01 to U-YLD-15, I-YLD-01 to I-YLD-08, I-ADM-07d, U-SCR-29 to U-SCR-31 and I-SCR-19 are new; U-SCR-07, U-SCR-14, U-SCR-18, I-SCR-15a, I-SCR-16, I-READ-06, I-DB-01 and I-OPS-05 are extended.
- The service's connection budget grows by one (about 26, LLD 23.5).
- Tech debt: records older than the 12-month window are not recomputed by an NSDL publish; no holiday calendar.
