# 0028 — Decide each bond's price basis

Date: 2026-12-22
Status: accepted (G2 approved 2026-12-22; [design](../specs/yield-price-basis-hld.md)). Revises the price convention of [0021](0021-bond-yield-method.md) ("clean BSE prices with accrued interest added").

## Context

Decision 0021 takes every `fgroup` close as clean and adds accrued interest. Its calibration proved that for BSE's reported (`icdm`) prices, not for `fgroup` closes. On 21 September and 1 October 2026 the same-day comparison of the two gives a median gap of about −0.5 per ₹100, but about one bond in ten, mostly public-issue retail NCDs, closes about one accrued-interest amount above BSE's clean price (`INE532F07GZ4` +6.70, `INE733E07JI1` +6.39, `INE787H07420` +4.20 per ₹100). For those bonds interest is counted twice: the yield is understated or hidden as `OUT_OF_RANGE`. Owner answers of 2026-12-22: decide per bond, first from `icdm`, then from the bond's `fgroup` price history, otherwise clean; record the source; apply it to all three yields; store it on every record; recompute a bond when its decision changes; show a short line on the bond page and send the basis in the API.

## Decision

- Each bond has one decision: basis `CLEAN`, `DIRTY` or `ACCRETED` (cumulative), source `SOURCE`, `INFERRED` or `DEFAULT`, stored in `securities_data.security_price_bases` with its evidence counts and on each yield record (`price_basis`, `price_basis_source`, V17).
- The rule (LLD 26.4) reads the bond's BSE summaries of the 12 months to its own latest trade, with the same days' reported prices; only days whose cash flows build vote or fit. It decides in order: no accrual question, or no building day (`CLEAN`/`DEFAULT`); cumulative by the schedule at the latest building day (`ACCRETED`/`INFERRED`); reported-price votes, each day voting clean when `|r| ≤ 0.35` and dirty when `|r − 1| ≤ 0.35`, with `r` the gap between close and reported price in accrued-interest units and at least ₹1 accrued per ₹100, at least two votes and a 2 : 1 majority deciding (`SOURCE`); a price-path fit `c = α + γ·t + β·a` over days that are not single-lot, only when the window crosses a coupon boundary and has at least 8 points, deciding only when `β ± 2` standard errors lies wholly inside 0.7–1.3 or −0.3–0.3 and no reported-price vote opposes it (`INFERRED`); otherwise `CLEAN`/`DEFAULT`. On the 46 stored days of 13 October to 18 December 2026, of 808 bonds, the cumulative step decides 149 `ACCRETED` and that fit decides 2 (657 stay `CLEAN`/`DEFAULT` without reported prices), and the fit changes no decision back; the first design's fit (no trend term, a no-boundary branch) decided 15 and changed 21 decisions, 8 bonds two or more times. Inference is a narrow fallback.
- `DIRTY` and `ACCRETED` take the close (and the VWAP price) as the price including accrued interest: clean = close − accrued, so dirty = clean + accrued still holds (LLD 24.4).
- Every write that changes a bond's evidence (bhavcopy, reported trades, NSDL, recompute) reviews it under the row lock it holds. A first decision recomputes nothing (the owner's recompute rewrites version 1); a source change relabels the records; a basis change recomputes every stored BSE summary of the bond in the same transaction, so all of a bond's records stand on its one decision whatever order the jobs ran in. The two jobs of one trade date give the same result in either order.
- Read OpenAPI 1.10.0 adds `yieldToMaturity.priceBasis` and `priceBasisSource` (nullable); `cleanPrice` is the stored clean price. The webapp shows one line for a non-clean basis (its decision 0019).
- Metric `YieldPriceBasis` (`Trigger`, `Basis`, `Source`; `Change`), counts in the yield log lines, `Price basis changed` per basis change; no alarm.
- Not shown: a `CLEAN`/`DEFAULT` bond carries no line on the bond page (owner answer, AC-10). A neutral line for `DEFAULT` ("We could not check whether BSE's price includes interest") is an owner option recorded in the plan, not adopted.

## Consequences

- LLD sections 20.12, 23.8, 24.1, 24.2, 24.4, 24.7 to 24.10 and 26.4 to 26.9; read OpenAPI 1.10.0 (after `bond-page-data`'s 1.9.0); bond-screener-web decision 0019.
- The thresholds are design values. Until task D-2b stores the first decision they may change without a new calculation version; the validation of decision 0029 (inference holdout, vote distribution with exact accrued interest) is read before then. Afterwards a threshold change is a calculation-version change.
- Most bonds will be decided by evidence only where `icdm` overlaps; inference adds few; the others stay `CLEAN`/`DEFAULT`, as today. `INE027E07AL1` (AC-5) is in neither local `icdm` file and the fit does not decide it on the stored days, so it may stay `CLEAN`/`DEFAULT` (plan Q3).
- Tests U-YLD-18 to U-YLD-25, U-SCR-41, I-YLD-09 to I-YLD-12, I-READ-13.
