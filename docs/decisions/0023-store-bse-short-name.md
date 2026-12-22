# 0023 — Store BSE's short name of each traded bond

Date: 2026-12-20
Status: accepted (G2 approved 2026-12-22; [design](../specs/bond-page-data-hld.md))

## Context

The bhavcopy's `sc_name` column, ignored since v1 (LLD 2.2), is BSE's short code for the bond, such as `1003EFSL35`: 12 characters padded with spaces, never blank in the 18,935 rows of the 46 bhavcopies of 13 Oct to 18 Dec 2026. Two ISINs (`INE103C07215`, `INE103C07231`) have two different short names on different days. The requirement (`bond-page-data`, C7) shows it as "BSE short name" and searches it. The test fixture `BSE_fgroup01012026.csv` is synthetic: its header has `Security Name` and `Weighted Avg Price`, which the real file does not, and lacks `sc_name` and `Maturity Date`, which it has.

## Decision

- `bse-debt-bhavcopy-csv-v3` selects `sc_name` as `security_short_name` (`text`, not required, trimmed, blank is no value); `bse-debt-bhavcopy-mapping-v3` maps it to the summary's `securityShortName`. The selected headers become twelve; a file without `sc_name` fails as a missing header does today (LLD 5.1).
- It fills the daily summary, not the security: each day keeps the name BSE sent, and a summary's columns are overwritten by a later file for the same trade date, nulls included (LLD 7). So a later file for that date with a blank `sc_name` sets the short name to `null`, by design: the summary holds what that day's latest file sent, as for every summary column. The screener takes the latest BSE summary's value, as it does for the scrip code, and sends it on every list row and on the details (decision 0024).
- Migration V16 adds `security_short_name TEXT` to `security_daily_market_summaries`, without a default, so adding it rewrites no row.
- The fixture is replaced by one with the real header, `Security_cd,sc_name,Open Price,High Price,Low Price,Close Price,Total Traded Volume,Number of Trades ,Total Turnover,ISIN No.,FACE VALUE,COUP0N (%),Maturity Date`, keeping its rows' cases.
- `Maturity Date` stays unselected (filled in 96 of 18,935 rows).

## Consequences

- LLD sections 2.2, 15.7 and 22.1 change.
- Deploy the release that carries v3 when no BSE job is queued; bhavcopies admitted after it are pinned to v3. The 46 stored bhavcopies get the short name when processed again (decision 0026).
- Tests: U-CSV-14 and I-CSV-10 are new; U-CON-01 and the golden bhavcopy cases are extended to the new fixture.
