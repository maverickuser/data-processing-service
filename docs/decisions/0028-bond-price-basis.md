# 0028 — Decide each bond's price basis

Date: 2026-12-22
Status: proposed (G2 pending; [design](../specs/yield-price-basis-hld.md)). Revises the price convention of [0021](0021-bond-yield-method.md) ("clean BSE prices with accrued interest added").

## Context

Decision 0021 takes every `fgroup` close as clean and adds accrued interest. Its calibration proved that for BSE's reported (`icdm`) prices, not for `fgroup` closes. On 21 September and 1 October 2026 the same-day comparison of the two gives a median gap of about −0.5 per ₹100, but about one bond in ten, mostly public-issue retail NCDs, closes about one accrued-interest amount above BSE's clean price (`INE532F07GZ4` +6.70, `INE733E07JI1` +6.39, `INE787H07420` +4.20 per ₹100). For those bonds interest is counted twice: the yield is understated or hidden as `OUT_OF_RANGE`. Owner answers of 2026-12-22: decide per bond, first from `icdm`, then from the bond's `fgroup` price history, otherwise clean; record the source; apply it to all three yields; store it on every record; recompute a bond when its decision changes; show a short line on the bond page and send the basis in the API.

## Decision

- Each bond has one decision: basis `CLEAN`, `DIRTY` or `ACCRETED` (cumulative), source `SOURCE`, `INFERRED` or `DEFAULT`, stored in `securities_data.security_price_bases` with its evidence counts and on each yield record (`price_basis`, `price_basis_source`, V17).
- The rule (LLD 26.4) reads the bond's BSE summaries of the 12 months to its own latest trade, with the same days' reported prices, and decides in order: no accrual question (`CLEAN`/`DEFAULT`); cumulative by the schedule (`ACCRETED`/`INFERRED`); reported-price votes, each day voting clean when `|r| ≤ 0.35` and dirty when `|r − 1| ≤ 0.35`, with `r` the gap between close and reported price in accrued-interest units and at least ₹1 accrued per ₹100, a 2 : 1 majority deciding (`SOURCE`); the least-squares slope of the close on the accrued interest over days that are not single-lot, trimmed once, with bands 0.7–1.3 and −0.3–0.3 across an ex-date or 0.75–1.25 and −0.25–0.25 inside one period (`INFERRED`); otherwise `CLEAN`/`DEFAULT`.
- `DIRTY` and `ACCRETED` take the close (and the VWAP price) as the price including accrued interest: clean = close − accrued, so dirty = clean + accrued still holds (LLD 24.4).
- Every write that changes a bond's evidence (bhavcopy, reported trades, NSDL, recompute) reviews it under the row lock it holds. A first decision recomputes nothing (the owner's recompute rewrites version 1); a source change relabels the records; a basis change recomputes the bond's 12-month window in the same transaction (older records wait for the next recompute, the existing tech debt). The two jobs of one trade date give the same result in either order.
- Read OpenAPI 1.10.0 adds `yieldToMaturity.priceBasis` and `priceBasisSource` (nullable); `cleanPrice` is the stored clean price. The webapp shows one line for a non-clean basis (its decision 0019).
- Metric `YieldPriceBasis` (`Trigger`, `Basis`, `Source`; `Change`), counts in the yield log lines, `Price basis changed` per flip; no alarm.

## Consequences

- LLD sections 20.12, 23.8, 24.1, 24.2, 24.4, 24.7 to 24.10 and 26.4 to 26.9; read OpenAPI 1.10.0 (after `bond-page-data`'s 1.9.0); bond-screener-web decision 0019.
- The thresholds are design values; the validation of decision 0029 reports how each step decides. A threshold change is a calculation-version change.
- Most bonds will be decided by evidence only where `icdm` overlaps or the price path is clear; others stay `CLEAN`/`DEFAULT`, as today.
- Tests U-YLD-18 to U-YLD-25, U-SCR-41, I-YLD-09 to I-YLD-12, I-READ-13.
