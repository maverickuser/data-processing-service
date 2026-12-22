# 0025 — The screener answers a bond's position in a list, for Previous and Next

Date: 2026-12-20
Status: accepted (G2 approved 2026-12-22; [design](../specs/bond-page-data-hld.md))

## Context

The prototype's bond page has Previous and Next, which move through the list the reader came from, with "3 of 779". The site cannot work this out: it may not filter, sort or count rows (bond-screener-web AGENTS.md), and the list it holds is paged. The requirement (`bond-page-data`, AC-7) asks for a route that takes an ISIN with the list's filters and sort and answers the position, the total, and the previous and next bonds, using the list's own matcher and sort.

## Decision

- A new route `GET /v1/screener/bonds/{isin}/position` takes every filter parameter of LLD 20.7 with `sort`, `order` and `volumePeriod`, parsed and validated exactly as the list parses them (every sort, `ytm` included, which decision 0020 added in read OpenAPI 1.8.0). `groupBy`, `group`, `pageToken` and any other parameter are a `400`: Previous and Next move through the flat list, even when the reader came from issuer groups (owner answer 6).
- It is stateless and computed from the serving copy in one pass, with no sort: rows failing the list's `ScreenerBondMatcher` are skipped; the others are counted; the bond's position is one more than the matching rows the list's comparator puts before it; the previous bond is the greatest of those, and the next the least of the rows after it. The comparator ends on the ISIN, so no two rows tie. `O(n)` comparisons over the copy's rows; no database read.
- The response is `{latestTradeDate, asOfDate, isin, position, total, previous, next}`; `previous` and `next` are `{isin, issuerName}` or `null` at either end. `total` equals the list's matching rows (and the facets' `totals.matching`) for the same parameters. When the bond is in the copy but fails the filters (a matured bond while matured bonds are hidden, for example), `position`, `previous` and `next` are `null` and `total` is still given. An ISIN that is not a row of the copy is a `404`, as for the bond details.
- The route has the screener's origin check, throttle (10 per second, burst 20), `Cache-Control: public, max-age=60`, problem handling, request log (route and mode `position`) and its own latency and 5xx alarms (LLD 20.10).
- The read OpenAPI 1.9.0 adds the path, together with decision 0024's properties.

## Consequences

- LLD sections 20 (route table), 20.10, 20.11, 20.14 (new), 23.2 and 23.8 change. Terraform adds the API Gateway route with the screener throttle and two alarms (`infra/application`); the site's CloudFront behaviour `/v1/screener/*` already forwards it.
- Copies loaded at different moments by different execution environments may give neighbours that disagree with a list page served by another environment by up to the copy's hour, as list pages already may (LLD 20.7, "Effect of a refresh between pages").
- bond-screener-web decision 0018 carries the list query in the bond page URL, which supersedes the parts of its decisions 0006 and 0013 that kept list state and Previous and Next out of the bond page.
- Tests: U-SCR-38, U-SCR-39 and I-SCR-21 are new; I-SCR-15b's mix, I-ADM-07c, I-OPS-05 and I-READ-06 are extended; S-08 is new.
