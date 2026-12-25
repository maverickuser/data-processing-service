# 0036 — Leave bonds too close to maturity out of the screener list

Date: 2026-12-25
Status: accepted (amends what [decision 0032](0032-too-close-to-maturity.md) shows in the list)

## Context

Since decision 0032 a bond whose price settles fewer than 91 days before its final redemption has no yield, and the list showed it with the reason `TOO_CLOSE_TO_MATURITY`. The owner decided on 2026-12-25 that such bonds are not to be returned in the list.

## Decision

- A row whose `ytm.reason` is `TOO_CLOSE_TO_MATURITY` matches no request of the list. `ScreenerBondMatcher` applies this, so the list (rows, groups, group expansion, search, sorts), the facets and the position agree.
- `includeMatured=true` does not bring such a row back: a matured bond whose last price settled close to redemption keeps that stored reason.
- The bond details and the volume series are unchanged, their issuer-wide numbers included.
- The stored records, the copy and the calculation are unchanged; no migration and no recompute.

## Consequences

- LLD sections 20.7, 20.8 and 20.14; read OpenAPI 1.12.0 (a behaviour change, no schema change); test cases U-SCR-45 and I-SCR-24, with I-SCR-22 replaced by the latter.
- The details' issuer bond count and issuer volumes can exceed what the list shows for that issuer; an issuer with only such bonds lists nothing.
- The rule follows the stored reason, not today's date: a bond near maturity with another reason, or whose last trade settled 91 days or more before redemption, stays listed.
