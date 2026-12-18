# 0015 — The screener answers a bond's or its issuer's volume series

Date: 2026-12-18
Status: accepted

## Context

The bond screener prototype opens a liquidity chart from any volume figure: daily, weekly or monthly bars over a chosen window, with a band showing the usual range, for one bond or for all of its issuer's bonds (gap analysis item A8). The daily volumes are stored in `security_daily_market_summaries`, but the site reaches only `/v1/screener/*`, and the owner asked that the browser do no calculation at all: the bars' totals, their drawn heights and the band come from the API.

## Decision

- A new route `GET /v1/screener/bonds/{isin}/volumes` answers a bond of the screener's copy, behind the screener's origin check, throttle, cache header and problem handling. `scope` is `BOND` (default) or `ISSUER`, `period` a volume period `1W` to `12M` (default `3M`), `bucket` `DAY` (default), `WEEK` or `MONTH`. A bond outside the copy, or `ISSUER` for a bond without an issuer name, is a `404`.
- The window ends on the copy's anchor date and starts after the volume period's exclusive start, as the list's `volumePeriod` does. The bonds are the bond alone, or every row of the copy with its issuer name, matured bonds included, as in the trading table of decision 0014.
- The market days are every BSE trade date in the window, whichever bond traded; a day on which the chosen bonds did not trade is a 0, so a quiet stretch shows. A bar holds the market days of one day, one Monday-to-Sunday week or one calendar month and gives its first and last market day.
- Units are exact. Each bar's `heightPercent` is its units as a whole percentage of the tallest bar's, rounded down, and is the only rounded value: it is for drawing. The band is the 25th to 75th percentile of the bars' units by nearest rank, so each end is one bar's units, with its height.
- Two statements in one read-only `REPEATABLE READ` transaction with a 5-second timeout read the window: the market days, found one at a time on the `(trade_date, exchange_name, isin)` index, and the chosen bonds' units per day. No copy change, no migration.
- The request log and the `ScreenerRequest` and `ScreenerLatency` metrics gain the route `volumes`; the route gets its own latency and 5xx alarms.
- The read OpenAPI moves to 1.4.0; the change only adds a path.

## Consequences

- LLD section 20.13 is new; sections 20 (route table), 20.10 (request log, alarms and their runbook), 20.11 and 23.2 name the new route.
- `period=1D`, a list volume period, is refused here: a one-day window has one bar.
- Terraform adds the API Gateway route `GET /v1/screener/bonds/{isin}/volumes` with the screener throttle and two alarms (`infra/application`). CloudFront needs no change.
- No processing contract changes, so no job needs a rerun and the release can be deployed at any time.
- Each uncached request reads the database: at most about 250 index probes for the market days and one indexed sum per chosen bond over the window. The route throttle, the edge's 60-second cache and the read function's reserved concurrency bound the load.
- The liquidity statistics (days traded, longest stretch without trades; gap analysis B6) stay out.
- Tests: U-SCR-01, U-SCR-07 and U-SCR-08 are extended; U-SCR-20, U-SCR-21 and I-SCR-17 are new; I-READ-06 covers the new path's responses against the OpenAPI document; I-ADM-07c covers the route, throttle and alarms.
