# Requirement: too close to maturity (yield-near-maturity)

Status: G1 approved by the owner, 2026-12-24 ("yes" to: replace the yield for every bond within 91 days of maturity, including the ones that show a yield today).

## Restated requirement

When a price settles very close to the bond's redemption, annualising the small gap between price and redemption value turns any small price error into a large yield swing. Those bonds today show either "Unusual price" (`OUT_OF_RANGE`), which wrongly blames the trade, or an in-range number that is mostly noise (INE08XP07449: 33.26% on a 12.5% coupon, 29 days; INE681R08125: 0.48% on 10.25%, 43 days). The screener shows a new honest reason instead: "Too close to maturity".

Threshold: a price error within the platform's existing "same price" tolerance (0.25 per 100, LLD 26.10, decision 0029) moves the yield by about (0.25% × 365 / d); at 91 days that is 1 percentage point. So the rule fires when the record's settlement date is fewer than 91 calendar days before the bond's final redemption date.

## Acceptance criteria

- AC-1: When days(settlement → final redemption date) < 91, each of the three figures (XIRR, street, VWAP) that would otherwise converge (shown) or be `OUT_OF_RANGE` gets reason `TOO_CLOSE_TO_MATURITY`: no value or percent sent; `ytm.status` UNAVAILABLE.
- AC-2: Data reasons keep priority (`NO_PRICE`, `MATURED`, `NO_CASH_FLOWS`, `MISSING_FUTURE_AMOUNTS`, `INCONSISTENT_SCHEDULE`, `IRREGULAR_SCHEDULE`); `NOT_CONVERGED` and `CALCULATION_ERROR` stay as they are.
- AC-3: The day count is from the record's settlement date (not today); the final redemption date is the same "final redemption" the calculator uses (the shared rule from schedule-partial-as-final where it has landed). Boundary tests at 90, 91, 92 days.
- AC-4: Price-basis decisions are unchanged for every bond: the decider's range step keeps reading the pre-rule verdict; thresholds unchanged (frozen since D-2b2). Asserted over fixtures including short-dated yearly-coupon bonds.
- AC-5: The raw converged value is stored for audit as for `OUT_OF_RANGE`, never sent.
- AC-6: Rows with the reason sort last in both orders, like other reasons.
- AC-7: Log lines carry a `tooCloseToMaturity` count; `YieldComputation{Outcome=TOO_CLOSE_TO_MATURITY}` is emitted; no alarm.
- AC-8: Read OpenAPI `ScreenerYieldReason` gains the value (minor version, coordinated with D-4); bond-screener-web resyncs and adds the text — short "Too close to maturity"; long "This bond matures within about 3 months of this price, so even a tiny price difference swings the yearly yield widely; no yield is shown." The text does not state the day count. Web ships its text before DPS deploys.
- AC-9: After deploy and the owner's recompute, no bond with settlement under 91 days from final redemption shows a value or `OUT_OF_RANGE` (about 94 bonds today: 25 Unusual price, 69 shown).

## NFR

- Correctness: exact date arithmetic; one rule for all three figures.
- Performance: within I-YLD-07 gates.
- Migration: widening the `security_yields` reason CHECKs is additive (decision 0001) but takes an ACCESS EXCLUSIVE scan: `lock_timeout` and a quiet window, as V17.
- Compatibility: new enum value is an OpenAPI minor; web before DPS.
- Rollout: one calculation version bump shared with schedule-partial-as-final if both ship before one recompute; otherwise its own version and recompute. Recompute not between 20:00 and 22:00 IST.

## Out of scope

`MATURED` shown on bonds with weeks left (schedule ends before the redemption date): noted, separate. Per-bond price-sensitivity thresholds.
