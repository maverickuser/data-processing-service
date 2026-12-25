# 0040. Derive principal repayments that the published interest proves

Date: 2026-12-25
Status: proposed (owner requirement approved; [design](../specs/derived-repayments-hld.md), LLD section 29).

## Context

Many traded bonds show no yield because NSDL omits a principal repayment or writes it in the wrong place, although its interest amounts fix the principal outstanding in each period. The owner requires: fix those where the figure is provable from published data, explain each derived figure with an info mark, and derive nothing where the data contradicts itself.

## Decision

- Three readings, only for a summary refused as `MISSING_FUTURE_AMOUNTS` or `INCONSISTENT_SCHEDULE`: the face value repaid at maturity (N1); principal inside an interest row (N2); instalments read from falling interest, only where each fall follows a published repayment date (N3). A fall with no published repayment date is not read.
- Every coupon after settlement must be accounted for, one principal must fit each changed row, every published repayment date must receive principal, and a published repayment amount that is neither interest nor the derived figure declines the schedule.
- The result is stored in `security_yields.schedule_repair` and shown through `scheduleNote` and the payment row's `repair` of decision 0038.
- One calculation version with decision 0034, the next free one (expected 7).

## Evidence

Analysis of 2026-12-25 on the stored schedules. With published principal hidden, the first prototype derived 529 schedules and 3 differed: `INE2O4L07016` (the first fitting fraction was taken, not the closest), `INE366T07220` (no split-year day count), `INE605Y07213` (a published repayment date got no principal). With the guards of LLD 29 the same analysis covers 602 schedules: 500 derived, all equal to the published principal within ₹1 and three days, 102 declined, none different. Two further wrong readings found on the way (`INE07HK07882`, `INE964R07101`) led to dropping the 1/1000 fraction. The guards were tuned on this same data, so the zero is not an independent test; U-YLD-85 keeps it as a regression and the owner reads each derived bond after the recompute.

At most 13 refused bonds derive: N1 `INE519Q08178`, `INE519Q08186`, `INE549K07DN1`, `INE05F407EK1`, `INE05F407EJ3`, `INE05F407EI5`, `INE05F407DY4`, `INE982X08091`; N2 `INE134E07CH9`, `INE342T07536`, `INE939X07275`; N3 `INE01YL07391`, `INE02YC07042`. A derived bond can still show another reason (price out of range, too close to maturity). Not derived: `INE511C07706` (one coupon is 28 days' interest for a 31-day period), `INE03K307140` (redemption contradicts the interest), `INE148I07UK6` and `INE14H407157` (no repayment rows), `INE07HK07825` (interest stops before the repayments), `INE104W07260` (interest contradicts the face value).

## Alternatives considered

- Reading falls with no repayment row: excluded by the owner's rule.
- One day-count convention per bond: declined most real schedules, NSDL mixes conventions.
- A per-ISIN list: not explainable and goes stale.

## Consequences

LLD 24.3 and section 29; read OpenAPI description version; `schedule_repair` gains `repayments` (no migration). Rollback: revert the rule and recompute.
