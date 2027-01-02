# Decision records

Decisions up to 2026-10-02 are recorded in the LLD itself. A design decision made after that date gets a short record here and an update to the LLD in the same PR.

File name: `NNNN-short-title.md`, numbered from `0001`. Each number is used once, and every record is listed below; `make check-docs` fails otherwise.

## Records

- [0001 — No NAT gateway, fetch Lambdas outside the VPC, and gated releases](0001-no-nat-and-gated-releases.md)
- [0002 — Daily outbox sweeper and weekly retention](0002-daily-outbox-sweeper-weekly-retention.md)
- [0003 — An ISIN list replaces the per-trade-date summary list](0003-isin-list-replaces-trade-date-summaries.md)
- [0004 — The bhavcopy coupon rate comes first, NSDL's is the backup](0004-bhavcopy-coupon-rate-first.md)
- [0005 — Request a security's details again: missing coupon rate or stale details](0005-request-details-again-without-coupon.md)
- [0006 — A public metrics endpoint for security data completeness](0006-security-metrics-api.md)
- [0007 — Read NSDL's interest cash-flow list too](0007-interest-cash-flow-schedule.md)
- [0008 — Request details again while any counted detail is missing; no monthly refresh](0008-rerequest-any-missing-detail.md)
- [0009 — An interest cash flow's amount comes from amountRedeem](0009-interest-cash-flow-amount.md)
- [0010 — Store each security's total issue size and seniority in repayment](0010-issue-size-and-seniority.md)
- [0011 — Screener read endpoints for the bond screener webapp, served from an in-memory copy](0011-live-screener-read-api.md)
- [0012 — A short final interest period keeps a bond's interest frequency](0012-interest-frequency-final-stub.md)
- [0013 — The screener filters by price and by credit enhancement](0013-screener-price-filter-and-credit-enhancement.md)
- [0014 — The screener answers one bond's details](0014-screener-bond-details.md)
- [0015 — The screener answers a bond's or its issuer's volume series](0015-screener-volume-series.md)
- [0016 — The screener answers values derived from stored data, so the site calculates nothing](0016-screener-derived-values.md)
- [0017 — Send each screener bond's time to maturity](0017-screener-time-to-maturity.md)
- [0018 — Chosen days and a volume range on the screener's volume series](0018-screener-volume-window-and-range.md)
- [0019 — NSDL's spelling of a public sector issuer](0019-psu-issuer-type-spelling.md)
- [0020 — Store a yield for every BSE summary when it is published](0020-store-bond-yields-at-publication.md)
- [0021 — How a bond's yield is computed](0021-bond-yield-method.md)
- [0022 — Store NSDL's bond page fields: names, industry, issue, tax, guarantees and options](0022-store-nsdl-bond-page-fields.md)
- [0023 — Store BSE's short name of each traded bond](0023-store-bse-short-name.md)
- [0024 — The screener sends the bond page fields, filters by industry, tax treatment and listed shares, and searches bond names](0024-screener-bond-page-fields.md)
- [0025 — The screener answers a bond's position in a list, for Previous and Next](0025-screener-bond-position.md)
- [0026 — Process stored source files again under the current contracts](0026-reprocess-stored-source-files.md)
- [0027 — Ingest BSE's reported trades (`icdm`) as a dataset](0027-bse-reported-trades-dataset.md)
- [0028 — Decide each bond's price basis](0028-bond-price-basis.md)
- [0029 — Yield calculation version 2: price basis, cumulative rule and validation](0029-yield-calculation-version-2.md)
- [0030 — A yield-range step for the price basis, and a relaxed validation target](0030-price-basis-range-step-and-validation-target.md)
- [0031 — Yield calculation version 3: partial redemption as final, issue-level amounts scaled, low redemption total](0031-partial-redemption-as-final.md)
- [0032 — Too close to maturity: no yield within 91 days of the final redemption](0032-too-close-to-maturity.md)
- [0033 — Reload the screener copies after a yield recompute](0033-reload-screener-copies-after-recompute.md)
- [0034 — A second pass for refused schedules (next free calculation version, with 0040)](0034-redemption-units-second-pass.md)
- [0035 — No negative yield is shown](0035-no-negative-yield.md)
- [0036 — Leave bonds too close to maturity out of the screener list](0036-hide-bonds-too-close-to-maturity.md)
- [0038 — Repair a payment schedule only where the bond's terms prove it (calculation version 6)](0038-schedule-repair.md)
- [0039 — Say why each bond has no yield](0039-no-yield-reasons.md)
- [0040 — Derive a principal repayment that the published interest proves](0040-derived-principal-repayments.md)
- [0041 — No yield is shown when the price basis is unknown and the two readings disagree (calculation version 8)](0041-hide-yields-on-unknown-price-basis.md)
- [0044 — Forward logs to HyperDX](0044-forward-logs-to-hyperdx.md)
- [0045 — The volume series carries the price, yield and trading chart](0045-trading-chart-in-volume-series.md)
- [0048 — Join a source record that a line break split in blank padding](0048-join-split-csv-records.md) (0046 and 0047 are bond-screener-web decisions)

## Template

```markdown
# NNNN — Title

Date:
Status: accepted | superseded by NNNN

## Context
What prompted the decision.

## Decision
What was decided, stated so it can be implemented.

## Consequences
What changes in the LLD, contracts, OpenAPI files, tests, or operations.
```
