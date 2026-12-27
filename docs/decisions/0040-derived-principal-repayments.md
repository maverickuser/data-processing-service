# 0040. Derive a principal repayment that the published interest proves

Date: 2026-12-25
Status: accepted, turned on with calculation version 7 (owner requirement approved; [design](../specs/derived-repayments-hld.md), LLD section 30).

## Context

Some traded bonds show no yield because NSDL omits the repayment or writes it inside the last interest payment, although the interest amounts prove it. The owner requires: fix those where the figure is provable, explain each, derive nothing from contradictory data.

## Decision

- The smallest safe subset. N1: the face value repaid at maturity, when every coupon after settlement is the rate on the full face value. N2: the final interest row holds exactly the whole face value and its coupon.
- Instalments read from falling interest (N3), any search for another principal and any tie-break are not built.
- A repayment row after the last interest date, within 16 days of the redemption date, whose amount is the stub coupon, is the final coupon; the principal goes on its date.
- Without a stub coupon to prove the gap, the last interest date must be within 4 days of the redemption date, and a blank later row within 16 days of the last interest, so that an omitted final coupon is not silently lost.
- N2 is read only from the interest on the final date. An amount is read as rounded (₹0.51) only when whole rupees of at least ₹50. A full redemption due on or before settlement declines.
- The exclusions of decision 0038 apply, and stored complete terms and a read redemptions file are required.
- Stored in `security_yields.schedule_repair`, shown through `scheduleNote` and the row's `repair`.
- One calculation version with decision 0034 (expected 7).

## Evidence

Analysis of 2026-12-25. Published principal hidden, with the guards added in the review of T2 (2026-12-27): 393 of 602 stored schedules derived, all equal, 209 declined (411 and 191 before those guards). LLD 30.6 lists what this does not cover. Bonds by the rule and exclusions:

- derive on the stored files examined (5): `INE549K07DN1`, `INE05F407EK1`, `INE05F407EJ3`, `INE05F407EI5` (N1), `INE134E07CH9` (N2);
- excluded because the stored redemption premium text is `NA` (2): `INE519Q08178`, `INE05F407DY4`;
- terms and redemptions file not examined, derive only if stored (2): `INE519Q08186`, `INE982X08091`;
- excluded for a step-up flag (1): `INE342T07536`.

## Alternatives considered

- N3 and fraction search: more bonds (two found), but needed tie-breaks and finer guards to avoid wrong readings.
- Reading `NA` as no premium: not taken; it would differ from decision 0038.

## Consequences

LLD 24.3 and section 30; read OpenAPI description version; `schedule_repair` gains `repayment` (no migration). Rollback: revert the rule and recompute.
