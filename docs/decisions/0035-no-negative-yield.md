# 0035 — No negative yield is shown

Date: 2026-12-25
Status: accepted (owner rule of 2026-12-25). Calculation version 5. Amends the shown range of [0021](0021-bond-yield-method.md); follows the placement of [0032](0032-too-close-to-maturity.md).

## Context

A converged yield from -5% to 50% was shown, so a price above everything a bond still pays showed a negative yield. The owner ruled that the service never shows one.

## Decision

- A XIRR, street yield or VWAP yield below zero gets `OUT_OF_RANGE` ("Unusual price"), with the value stored and never sent. Zero is shown (LLD 24.6).
- `TOO_CLOSE_TO_MATURITY` keeps precedence over it.
- The rule is `NegativeYieldRule`, applied by `ContainedCalculation` after the calculator. `YieldRange` keeps -5% to 50%, because the range step of the price basis (LLD 26.4, step 5) reads the calculator's reasons: raising the bound there would turn a `CLEAN` XIRR between -5% and zero into `OUT_OF_RANGE` and could decide such a bond `DIRTY`. No price-basis decision changes.

## Consequences

- No contract, OpenAPI, schema or web change: the reason and the value-with-reason rule exist.
- Stored records of earlier versions keep their negative values until the owner reruns the recompute (LLD 24.8) after the release.
- A bond whose negative `CLEAN` yield would be a plausible positive yield on `DIRTY` shows "Unusual price" instead of being re-decided. Changing that is a price-basis change with its own decision.
- The unmerged `docs/redemption-units` branch (decision 0034) also plans calculation version 5; it must move to version 6.
