# 0041 — No yield is shown when the price basis is unknown and the two readings disagree

Date: 2026-12-27
Status: accepted (owner rule of 2026-12-27). Calculation version 8. Amends the shown figures of [0021](0021-bond-yield-method.md); follows the placement of [0035](0035-no-negative-yield.md).

## Context

A bond with no evidence on its price basis is read as `CLEAN` by default ([0028](0028-bond-price-basis.md)). When BSE in fact quotes it with accrued interest included and much interest has accrued, the shown yield is far below the truth: `INE039A09OX6` (5,127 on 2026-12-04, face 5,000, coupon 8.72%) shows 0.59% where the other reading gives 20.61%; `INE549K07DN1` (1,042.48 on 2026-10-28, coupon 9.5%) shows 2.96% against 10.20%. The stored data cannot say which reading is right.

## Decision

- A XIRR, street yield or VWAP yield, each on its own, is not shown when all hold:
  - the record's price basis is `CLEAN` with source `DEFAULT`;
  - the bond has a coupon rate;
  - the shown figure is more than 3 percentage points below the coupon rate;
  - the same figure with the price read as including accrued interest (`DIRTY`) is shown-valid and more than 3 percentage points above the shown figure.
- Exactly 3 points is not more. The second gap is measured from the shown figure, not from the coupon: `INE549K07DN1`'s `DIRTY` 10.20% is less than 3 points above its coupon and it is hidden. A `DIRTY` figure that has a reason hides nothing.
- The figure gets the new reason `PRICE_BASIS_UNKNOWN`. Its value is stored and never sent.
- `TOO_CLOSE_TO_MATURITY` and `NegativeYieldRule` take priority. The rule, `PriceBasisUnknownRule`, is applied last by `ContainedCalculation`, contained per bond. The calculator, `YieldRange` and the price-basis decider are unchanged, so no price-basis decision changes.
- The reason's sentence (`noYieldReason`, [0039](0039-no-yield-reasons.md)): "We cannot tell whether this price includes the interest built up since the last payment. The two readings give very different yields, so we show neither."

## Consequences

- Migration V21 widens the reason lists and value-with-reason checks of `security_yields`; additive.
- Read OpenAPI 1.17.0: `ScreenerYieldReason` gains `PRICE_BASIS_UNKNOWN`. The web app must accept it before this service is deployed.
- The yield log lines gain `priceBasisUnknown`; `YieldComputation` can carry `Outcome=PRICE_BASIS_UNKNOWN`. No alarm: it is a data condition.
- Stored records of earlier versions keep their yields until the owner reruns the recompute (LLD 24.8) after the release.
- A premium bond with little accrued interest is still shown: its two readings are close.
- A bond that really is quoted clean at a large premium with much accrued interest is hidden too; nothing stored can tell the cases apart.
- Rollback: do not plain-revert once a row with the reason is stored, because the previous release cannot read it. Keep the reason readable, disable the rule and recompute. The same applies to a Lambda alias rollback.
