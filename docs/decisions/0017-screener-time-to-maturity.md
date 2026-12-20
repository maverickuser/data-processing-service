# 0017 — Send each screener bond's time to maturity

Date: 2026-12-20
Status: accepted (the owner asked for the fix)

## Context

The webapp works out "N months left" in the browser from `redemptionDate` and `asOfDate`, counting whole calendar months. A bond redeeming in 30 days reads "0 months left". The reference prototype shows "30 days left". The owner's rule is that the browser does no arithmetic, so the day count has to come from the API.

## Decision

Every screener bond (list rows, a group's single bond and the details' `bond`) carries `timeToMaturity`: `value` with `unit` `DAYS` (under 60 days), `MONTHS` (under 12 whole calendar months) or `YEARS` (one decimal place), `null` without a redemption date or once matured. The months and years rules are those the webapp applied before, so only bonds within 60 days read differently.

## Consequences

LLD 20.6 and 20.7, read OpenAPI 1.6.0 and U-SCR-27 change. No migration, processing contract or infrastructure change. The property is additive: the deployed webapp ignores it until it is updated.
