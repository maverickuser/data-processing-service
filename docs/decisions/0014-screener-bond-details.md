# 0014 — The screener answers one bond's details

Date: 2026-12-18
Status: accepted

## Context

The bond screener prototype opens a page per bond: its issue date, security cover and collateral, its trading beside its issuer's other bonds, and its future payments for a chosen number of bonds. The live site has no such page, and the API offers nothing it could be built on (gap analysis items A1, A2, A4, A5, A7 and A9). The data is stored already: `securities.allotment_date`, `original_face_value`, `asset_coverage_basis` and `asset_coverage_value`, `security_collateral_assets`, and NSDL's scheduled cash flows in `security_cash_flows`. The owner chose a new screener route over the existing security route, and asked that the browser do no calculation at all: every sum and product, the quantity stepper's included, comes from the API.

NSDL gives two cash-flow lists. The `SCHEDULE` list holds per-bond rupee amounts (89,400 on a ₹10 lakh bond at 8.94%), and a partial or full redemption's amount includes that period's interest (1,340.41 = 1,250 principal + 90.41 interest, with `newFaceVal` the face value after it). The `INTEREST` list's amounts are in another unit and do not add up to the schedule.

## Decision

- A new route `GET /v1/screener/bonds/{isin}?quantity=1..10000` answers a bond of the screener's copy, behind the screener's origin check, throttle, cache header and problem handling. A bond outside the copy is a `404`.
- The row comes from the copy; three statements on the ISIN read the issue date, cover, collateral assets and the `SCHEDULE` cash flows in one read-only transaction with a 5-second timeout. No copy change, no migration.
- Collateral assets are not shown for a bond whose backing is `UNSECURED`.
- The trading table gives, for 1W, 1M, 3M and 6M, the bond's traded units and the sum over the copy's rows with the same issuer name, with that count of bonds.
- `CashFlowScheduler` builds the table: one payment per event type and due date (the latest recorded), the face value followed through partial and full redemptions, principal and interest apart where they can be told apart, only payments after the as-of date, each on one bond and on `quantity` bonds, with both totals. A part that cannot be known is `null`, and a total with any `null` part is `null`, rather than a guess. Only the `SCHEDULE` list is used.
- The request log and the `ScreenerRequest` and `ScreenerLatency` metrics gain the route `bond`; the route gets its own latency and 5xx alarms.
- The read OpenAPI moves to 1.3.0; the change only adds a path.

## Consequences

- LLD section 20.12 is new; sections 20 (route table), 20.10 (request log, alarms), 20.11, 23.2 and the metric table name the new route.
- Terraform adds the API Gateway route `GET /v1/screener/bonds/{isin}` with the screener throttle and two alarms (`infra/application`). CloudFront needs no change: its `/v1/screener/*` behaviour already forwards the path and every query string.
- No processing contract changes, so no job needs a rerun and the release can be deployed at any time.
- Each uncached request reads the database: three indexed statements on one ISIN. The route throttle, the edge's 60-second cache and the read function's reserved concurrency bound the load.
- Yield to maturity, guarantor, and the payments' record dates stay out (gap analysis B and C).
- Tests: U-SCR-01, U-SCR-07 and U-SCR-08 are extended; U-SCR-18, U-SCR-19 and I-SCR-16 (with a timeout and a missing recording time) are new; I-READ-06 covers the new path's responses against the OpenAPI document; I-ADM-07c covers the route, throttle and alarms.
