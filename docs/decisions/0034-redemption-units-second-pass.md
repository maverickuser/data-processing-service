# 0034 — A second pass for refused schedules

Date: 2026-12-25
Status: accepted, turned on with calculation version 7 (requirement G1 approved 2026-12-25; design awaits G2; [design](../specs/redemption-units-hld.md)); delivered with [0040](0040-derived-principal-repayments.md). The `docs/redemption-units` branch and plan are retired. Amends [0031](0031-partial-redemption-as-final.md) (its refusal of `INE549K07IV3`, AC-B2 of its requirement, and no scaling after a repayment) and [0021](0021-bond-yield-method.md) (the 14-day redemption date tolerance).

## Context

After version 4 some traded bonds still show "Schedule unclear" although their schedule can be read with certainty: the redemption is listed for many bonds beside one-bond coupons; an issue-level schedule has been partly repaid; a redemption carries a record date years before its due date; two stored entries of a long-past coupon tie; the final due date is 15 or 16 days from the redemption date. Some with unpublished partial amounts show "Schedule unclear" instead of "Not yet published". The owner requires that no bond that computes today may change, that stored data, contracts and the web stay as they are, and that NSDL day and month swaps are never corrected.

## Decision

- The rules of LLD 24.3 run as before (the standard pass). Only a day it refuses with `INCONSISTENT_SCHEDULE` or `MISSING_FUTURE_AMOUNTS` is built again with the new rules (the second pass). This holds "no computing day changes" by construction instead of by inspecting data.
- Second pass: the redemption is read as the face value under the proofs of step 5.0 (b), including every coupon within 5% of rate times days over 365 and a close from 0.5 to 1.5 times face; an issue-level schedule is scaled after repayments when face values and repayments agree on one factor; a redemption record date more than 60 days before its due date is ignored; a tie wholly before the current accrual period is ignored; the tolerance is 16 days, with a zero-coupon bond below face 15 or 16 days away reported as `MISSING_FUTURE_AMOUNTS`; missing partial amounts are `MISSING_FUTURE_AMOUNTS`.
- The price basis decision reads second-pass days only for a bond with no standard building day.
- One calculation version with decision 0040, the next free one (expected 7); the owner runs one recompute.
- Conservative answers to the design's open questions: a redemption above face whose record date is ignored computes only when decision 0038's check corrects its coupon (`INE020B07IG5`, `INE020B07IH3`); the price bound stays 0.5 to 1.5 times face.
- No correction of stored dates or amounts, and no rule for one ISIN.

## Alternatives considered

- Changing the rules in place and relying on a data comparison to show nothing moved: the comparison covers only the stored days of one date.
- Correcting the stored rows: overwrites the source, forbidden by the requirement and by the append-only rule.

## Consequences

LLD 24 and 26.4 change; test cases U-YLD-41 to U-YLD-48 and I-YLD-17. The log lines gain `unitRedemptions`. No schema, IAM, metric or alarm change. A yield built on amounts read for one bond (the unit redemption, and issue-level scaling in either pass) stores that reading, and the bond page shows the same figures with a note saying what NSDL lists (LLD 30.4; read OpenAPI 1.16.0, descriptions only). Records of a refused bond's older days may move from a reason to a figure at the recompute. Rollback: revert the code and recompute.
