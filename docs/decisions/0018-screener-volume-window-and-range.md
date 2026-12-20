# 0018 — Chosen days and a volume range on the screener's volume series

Date: 2026-12-20
Status: accepted (the owner asked for the site's custom chart dates and volume range)

## Context

The volume series offered fixed periods ending on the latest trade date. The site may not filter or compare values itself (its decision 0012), so chosen dates and a reader's own range per bar have to be worked out here.

## Decision

`GET /v1/screener/bonds/{isin}/volumes` (read OpenAPI 1.7.0) takes `from` and `to` (`yyyy-MM-dd`), instead of `period`, and `minUnits` and `maxUnits` (0 to 999,999,999,999). `from` after `to`, or either with `period`, is a `400`. Chosen days are moved into the twelve months the copy covers. The response adds `lastDay`; `period` is `null` for chosen days; with a range, each bar has `inRange` (units above 0 and within the ends) and `range` carries the ends, `barsInRange` and `barCount`. Without one, both are `null`.

## Consequences

Additive for callers that send no new parameter, except that a client must accept the new properties. Deploy before the site that uses them; roll the site back first.
