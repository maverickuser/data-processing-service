# 0030 — A yield-range step for the price basis, and a relaxed validation target

Date: 2026-12-24
Status: accepted (owner, R-VALIDATE, option 1). Amends [0028](0028-bond-price-basis.md) (the rule's steps) and [0029](0029-yield-calculation-version-2.md) (the validation target, requirement AC-8).

## Context

The validation of LLD 26.10 (`make test-validation`, every stored day of 13 October to 18 December 2026 with the backfilled reported prices) missed AC-8's target on population (c): median absolute gap 16.62 bp and 63.5% within 25 bp (version 1 convention 17.58 bp, 62.1%) against at most 10 bp and at least 80%. The gap is mostly not the basis: choosing the best basis per day would reach only 8.71 bp and 81.3%, the basis whose price is nearer the close 9.73 bp and 79.3%, and restricting to days with `|a| ≥ 1` worsens it to 24.07 bp and 54.8%; the XIRR at BSE's own weighted average price `w` matches BSE's yield within 0.51 bp at the median, so the residual is the `fgroup` close against `w`, different trades. `INE027E07AL1` (AC-5) had no `icdm` row on any of its 12 days, so plan Q3 (C) left it `CLEAN`/`DEFAULT`; the range step would decide it `DIRTY` (XIRR on clean −8.37%, on dirty 9.01%), and no `SOURCE` decision contradicted any of the 21 bonds it would decide.

## Decision

- AC-8: on population (c), the median absolute gap is at most 20 bp and at least 60% are within 25 bp.
- Plan Q3 (B): a range step, step 5 of LLD 26.4, after the reported-price votes (step 3) and the price-path fit (step 4) and before the default: `DIRTY`/`INFERRED` when, at the bond's latest building day, `a ≥ 1.0` per ₹100, the XIRR on the close is `OUT_OF_RANGE` on `CLEAN` and shown on `DIRTY` (as `BondYieldCalculator` computes it, LLD 24.6's range), and no reported-price vote in the window is clean. It never overrides a `SOURCE` decision. `PriceBasisDecider` takes the calculator by its constructor.
- Step 4 is kept (its holdout shows no disagreement with a `SOURCE` decision).

## Consequences

- LLD 26.4 (step 5, the default becomes step 6) and 26.10 (target, items 3 and 7); requirement AC-2 and AC-8; HLD sections 5 and 9; plan Q1 and Q3.
- `PriceBasisValidationTest` asserts the new target and that step 5 decides exactly the bonds item 7 computes. Rerun on 2026-12-24 on the same inputs: 16.66 bp, 63.7% within 25 bp, met; step 5 decides 19 bonds, `INE027E07AL1` among them.
- No calculation version change: no decision is stored before D-2b (LLD 26.4, "Thresholds").
- Accepted risks: a wrong close that falls in range on `DIRTY` (a stale close, a distressed bond, an odd lot) is shown as dirty with a plausible yield instead of hidden; the basis can change back when a later close brings the clean yield into range, which recomputes the bond (LLD 26.6).
- Tests: U-YLD-20 (range step cases), U-YLD-26, I-YLD-07 rerun.

## Amendment 2026-12-24 (D-2a5): coupon plausibility of the range step

Evidence (owner, BSE debt market pages via `icdm`, 4 of the 10 spot-check bonds of step 5): `INE027E07AL1` matches `DIRTY` (BSE 8.3–8.9%, ours 9.0%); `INE121A07RO8` is near (BSE 9.0%, ours 7.5%); `INE027E07BC8` (BSE 10.1%, ours 20.4%) and `INE549K07EE8` (BSE 9.5%, ours −3.4%) have a bad close that the plain range step turned into a plausible-looking wrong yield.

Decision: step 5 additionally requires `|XIRR on DIRTY − coupon rate| ≤ 0.03` as decimals, inclusive, in `BigDecimal`. A bond without a coupon rate, or with a stored rate of 0 (NSDL's `0` or `0%`, for example `INE368Y08018`, `INE741K07504`; a 0% coupon says nothing about a plausible yield; added after review of #172), is not decided by step 5 (zero-coupon and cumulative bonds never reach it). The rate is `coupon_rate_value ÷ 100`, whatever `coupon_rate_source` says; it becomes a field of `YieldInputs` read by the existing `SECURITY_DATES` query, read only by the decider, never by the calculator (LLD 24.1, 26.4 step 5, 26.10 item 7).

Rerun of `make test-validation` (inputs re-extracted with the coupon rate, other rows byte-identical): population (c) 16.62 bp, 63.5% within 25 bp (192 of 199 compared), AC-8 met; step 5 decides 7 of the previous 19 bonds (`INE027E07AL1`, `INE121A07RO8`, `INE148I07WE5`, `INE530L07954`, `INE549K07FC9`, `INE549K08210`, `INE859C07220`); `INE027E07BC8` and `INE549K07EE8` are `CLEAN`/`DEFAULT`. Holdout: 2 agreements, 0 disagreements, 10 undecided. No calculation version change (no decision is stored before D-2b).
