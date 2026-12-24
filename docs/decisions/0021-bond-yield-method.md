# 0021 — How a bond's yield is computed

Date: 2026-12-20
Status: accepted (G2 approved 2026-12-21; [design](../specs/bond-yield-hld.md)). Its price convention (every `fgroup` close taken as clean) is revised by [0028](0028-bond-price-basis.md), and its "paid at maturity" rule by [0029](0029-yield-calculation-version-2.md); its "no full redemption among the kept payments" reason is narrowed by [0031](0031-partial-redemption-as-final.md) (calculation version 3: a partial redemption that zeroes the outstanding face value is the final one), and its "amounts are per bond" and refusal of issue totals by 0031's proven issue-level scaling, with a redemption total below half the face value reported as `MISSING_FUTURE_AMOUNTS`

## Context

Decision 0020 stores a yield per BSE summary. The owner's G1 answers fix the conventions: XIRR as the headline, an ISMA street yield in the details, clean BSE prices with accrued interest added, the close price for the headline and a VWAP yield beside it, settlement on the next weekday, no yield (and a stated reason) when NSDL lists a future date without its amount, yield to maturity only, and a converged value outside −5% to 50% stored but not shown. SEBI's circular of 13 May 2025 (now clause 9 of Chapter XXII of the NCS Master Circular) dates yield cash flows by their scheduled due date, unadjusted; the master circular's Chapter III sets Actual/Actual for interest. The repository allows no `float` or `double` (U-ARCH-03). No retrieved text states that the bhavcopy price is clean or gives its settlement cycle, and none prescribes XIRR; on 2026-12-20 the owner chose to proceed on clean prices, to calibrate the settlement rule on BSE's `icdm` yields and then fix it, to keep XIRR without claiming SEBI prescribes it (the site says "YTM, worked out as XIRR"), and to add `IRREGULAR_SCHEDULE` for the street yield only. The owner also ruled that Excel is not required as the XIRR oracle: established libraries are (QuantLib and `pyxirr`), while production keeps this repository's own `BigDecimal` solver. An independent design review (2026-12-20) found that accrual read from `CashFlowScheduler`'s split would call a redemption premium interest, and that the first rules let a schedule without a redemption produce a yield; the rules below correct both.

## Decision

- **Inputs.** NSDL's `SCHEDULE` entries (per-bond amounts), the last recorded per event type and due date (`CashFlowScheduler.latestPerEvent`), each with its kind, amount, record date and recording time. Only totals and kinds are used, never `CashFlowScheduler`'s principal and interest split, which follows `original_face_value` (NSDL's issue price). Allotment and redemption dates, and the summary's face value. Due dates, never payment dates.
- **Settlement.** The next weekday after the trade date (see Evidence: the calibration cannot tell it from T+0).
- **Moved payments.** Resolved first, over all payments and before settlement or record dates are looked at: payments of one kind fewer than 15 days apart (not a short final period) keep only the one recorded last; a tie is `INCONSISTENT_SCHEDULE`. Coupon dates, the accrual dates and the kept payments are read only from the resolved list.
- **Ex-interest.** A resolved payment with a record date on or before settlement is the seller's and is left out; accrued interest restarts from it and is negative until it is paid.
- **Coupon dates** are the due dates of resolved `INTEREST` payments whose amount is above 0 or not stored (LLD 24.3): a past coupon without an amount still counts as a coupon date for the accrual start, and a kept one without an amount ends as `MISSING_FUTURE_AMOUNTS`. **Accrued interest** is the next kept coupon's amount × days since the previous coupon date (or allotment) ÷ days in the period, rounded to paise; 0 for zero-coupon bonds, bonds paid at maturity and when no kept payment is a coupon. A redemption premium is a cash flow, never accrual.
- **Figures.** XIRR on close + accrued (Actual/365 Fixed, annual compounding); street yield on the same dirty price (ActualActual ISMA with notional periods, aligned with QuantLib's schedule-based ISMA; yearly by anniversaries for zero-coupon bonds and bonds paid at maturity, checked before the frequency; otherwise at the coupon frequency; none for `OTHER`, reason `IRREGULAR_SCHEDULE`); VWAP yield, an XIRR on turnover ÷ volume (to paise) + accrued. The street yield's compounding is stored and sent.
- **Reasons**, in order: `NO_PRICE`; `NO_CASH_FLOWS`; `MATURED` (redemption date on or before settlement, or every payment due after it ex-interest); `INCONSISTENT_SCHEDULE` by dates and kinds (a near-duplicate tie; no payment due after settlement while the bond has not matured; no full redemption among the kept payments; a payment after the last one; that one 15 days or more from the redemption date, which also refuses perpetuals redeemed at a call date; no accrual start); `MISSING_FUTURE_AMOUNTS`, before any amount check; `INCONSISTENT_SCHEDULE` by amounts (a negative amount; kept redemptions outside 0.5 to 5 times the summary's face value; with several full redemptions, any but the last at or above face value or a total above 1.25 times it); then `NOT_CONVERGED` or `OUT_OF_RANGE` (also for a root beyond the search bracket); `CALCULATION_ERROR` for a contained defect (decision 0020); `NOT_YET_COMPUTED` when no record exists.
- **Face value convention.** BSE's bhavcopy `FACE VALUE` is the outstanding face value after partial redemptions, and its price is per that face value (see Evidence); the face-value check compares it with the redemptions still due to the buyer.
- **Solver.** Present values at 20 digits with incremental discount factors, own `exp` and `ln` at 25; bracketed Newton from a cash-weighted guess, with bisection, over −99% to +1,000%; tolerance 1e-14 on the bracket or 1e-12 of the dirty price on the residual together with a Newton step of at most 1e-12 (so a payment a day away still gives the rate within 1e-10); 200 iterations; 12 stored decimal places; an `ArithmeticException` is `NOT_CONVERGED`. Budget: 2 ms of CPU per summary at the worker's vCPU share.
- **Oracles.** XIRR: QuantLib `CashFlows.yieldRate` and `pyxirr.xirr`, both within 1e-6. Street yield: QuantLib `ActualActual(ISMA, schedule)` on a schedule that starts at the coupon period containing settlement (so ex-interest trades are defined), and Python `decimal` hand values where the LLD's period rules and QuantLib differ by design (LLD 24.11). Excel is not used (owner, 2026-12-20).
- **Calculation version** 1, raised with a decision record whenever a rule changes; the owner then reruns the recompute.

## Evidence

`src/test/resources/fixtures/yield/calibration/` (scripts `calibrate_icdm.py`, which applies these rules, and `face_value_check.py`; extracted inputs; per-bond results; README with both outputs).

**Price and settlement.** BSE's `icdm01102026.csv` (trade date Thursday 1 October 2026) gives a weighted average price per 100 and BSE's weighted average yield (two decimals) for 423 ISINs; 60 have NSDL cash flows fetched by the worker; 51 are computable and 9 are refused with the reasons above. One example: ICICI Bank 6.67% 2028 (`INE090A08UF5`, not among the 60; schedule assumed annual on 26 November), price 97.99, BSE yield 7.69: XIRR of price plus accrued interest 7.6917% (T+0), price taken as dirty 10.81%. Over the 46 "core" bonds (within 5 bp of BSE under at least one settlement rule):

| Method | n | Mean abs error (bp) | Median (bp) | Within 1 bp | Within 5 bp |
|---|---|---|---|---|---|
| XIRR, clean + accrued, T+0 | 46 | 0.63 | 0.34 | 80% | 98% |
| XIRR, clean + accrued, next weekday | 46 | 0.67 | 0.29 | 76% | 100% |
| XIRR, clean + accrued, next business day | 46 | 0.89 | 0.35 | 76% | 98% |
| XIRR, price taken as dirty, T+0 | 46 | 38.03 | 16.27 | 20% | 33% |
| Street yield, T+0 | 46 | 38.77 | 43.14 | 9% | 15% |

Over all 51: median errors 0.41, 0.35, 0.38, 16.37 and 43.28 bp; within 5 bp 88%, 90%, 88%, 31% and 14%.

- Clean price plus accrued interest and XIRR are confirmed: they match BSE inside its rounding, the alternatives do not.
- The settlement rule is not identified: T+0 and next weekday are each closer for about half the core bonds (23 : 21) and differ by a median of 0.05 bp. Next weekday stays (owner answer 7), the only rule with every core bond within 5 bp; next business day is worse (15 : 31).

**Face value.** For the 27 traded bonds whose NSDL schedule shows a partial redemption before their first trade in the 13 Oct–18 Dec 2026 bhavcopies, the bhavcopy `FACE VALUE` is the reduced face value (₹400 on a ₹1,000 issue after three partials; ₹66,667 on ₹1,00,000 after one), stepping down as further partials fall due. Over all 4,782 traded bond-days, the redemption total still due for the buyer ÷ the bhavcopy face value has a median of 1.000; 85% lie within 1% and 97.6% within 0.5 to 5. Those outside are unit mismatches and issue totals (ratios of 10 to 3,360,700) and a few schedules missing their final redemption (below 0.02).

**Schedule rules.** Instalments labelled "Full Redemption" (`INE03K307215`, 2 × ₹50,000; `INE1VXE07023`, 1.03 times face value) match BSE within 0.5 bp. NSDL's final due date is one day off the instrument's redemption date for `INE01HV07593`, `INE01HV07627` and `INE658F08110`, all within 0.5 bp of BSE, hence the 15-day tolerance. Refused: `INE549K07IV3` (₹10,000 against a ₹1,000 face value) and three issue-total schedules; `INE062A08314`, a perpetual (31 Dec 9999) whose schedule redeems at a call date and which BSE yields to that call; `INE148I07YM4`, `INE08XP07530` and `INE939X07275`.

- Remaining outliers (5 of 51): `INE918K07QV3` (zero-coupon, NSDL omits the premium BSE implies: a wrong yield inside the range) and four unexplained at 26 to 66 bp.
- Limits: one trading day of `icdm` (the archives hold no other `icdm` file), and `icdm` reports a different trade population from the `fgroup` bhavcopy the service reads.

## Consequences

- LLD sections 24.2 to 24.6 state the rules; `StoredCashFlow` gains `recordDate`, `CashFlowScheduler.latestPerEvent` becomes public, and `InterestSchedule` gains a factory from a full date list (LLD 24.1).
- Golden values from QuantLib-Python and `pyxirr`, and hand values from Python `decimal`, generated offline by a checked-in script, and real-bond snapshots, are test inputs (LLD 24.11). Requirement AC-4 is updated accordingly (owner, 2026-12-20).
- A calibration over more `icdm` days can revisit the settlement rule; a change raises the calculation version.
- Known limits (tech debt): no exchange holiday calendar; a zero-coupon bond whose NSDL redemption omits a premium gets a wrong yield inside the range; a payment moved by 15 days or more is not detected; a missing record date is read as cum-interest; interest folded into a redemption amount would not accrue (none seen in the 60 calibrated bonds).
