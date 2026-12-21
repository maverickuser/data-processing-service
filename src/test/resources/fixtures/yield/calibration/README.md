# Settlement and price calibration against BSE's icdm file (decision 0021)

An offline check, not a test: nothing in the build reads these files. It answers two questions the design could not settle from a published text (bond-yield HLD, section 3.1): is the bhavcopy price clean, and on which day does a trade settle.

## Inputs

- BSE's `icdm01102026.csv` (trade date Thursday 1 October 2026; 423 ISINs), which gives a Weighted Average Price per 100 of face value and BSE's Weighted Average Yield, to two decimals.
- NSDL's coupon-details and instrument-details JSON as the worker fetched them (raw files kept in S3 until about 19 January 2027), for the 60 of those ISINs that the worker had fetched. The public read API cannot replace them: its cash flows start at the as-of date (20 December 2026) and carry no record dates.
- No other icdm file is in the 13 October to 18 December 2026 archives (they hold `fgroup` files only), so this is one trading day.

`icdm-01102026-inputs.csv` holds the extracted rows (ISIN, coupon, icdm face value, price and yield, allotment date, and each NSDL cash flow), so the calibration reruns without the raw files.

## Method

`calibrate_icdm.py` (Python 3 standard library; binary floating point is fine at 0.01 percentage point):

- Cash flows and reasons as in LLD section 24.3, in its order: NSDL's per-bond amounts by unadjusted due date, the last recorded per event and due date; moved payments resolved over all payments (one NSDL file has one recording time, so a near-duplicate cluster here is a tie and refused); a payment whose record date is on or before settlement left out; `MATURED`, the date and kind checks, `MISSING_FUTURE_AMOUNTS`, then the amount checks (kept redemptions within 0.5 to 5 times the icdm face value; with several full redemptions, none but the last at or above face value and their total at most 1.25 times it).
- Dirty price: the icdm price ÷ 100 × the outstanding face value (the icdm face value, or the remaining principal if smaller) plus accrued interest as in LLD section 24.4 (coupon dates are `Interest` payments above 0; rounded to paise).
- XIRR as in LLD section 24.5 (Actual/365 Fixed, annual compounding), under three settlement dates: T+0 (1 October), next weekday (2 October, a Friday exchange holiday) and next business day (5 October). Also the XIRR with the price taken as already dirty, and the street yield at the coupon frequency with LLD 24.5's periods (counted from the coupon period containing settlement, ex-interest coupons included; notional periods for irregular ones; zero-coupon by anniversaries).
- Error: computed yield − BSE's yield, in basis points. BSE rounds its yield to 0.01%, so ±0.5 bp is rounding.

Rerun:

```
python3 -I calibrate_icdm.py calibrate icdm-01102026-inputs.csv icdm-01102026-results.csv
python3 -I calibrate_icdm.py extract <icdm csv> icdm-01102026-inputs.csv <raw NSDL dir> [...]   # only with the raw files
python3 -I face_value_check.py <raw dir> [...]                                                # only with the raw files
```

## Results (output of the calibrate step)

```
bonds in inputs 60, compared 51, excluded 9
  excluded INE062A08314: INCONSISTENT_SCHEDULE (redemption date)
  excluded INE08XP07530: INCONSISTENT_SCHEDULE (full redemption)
  excluded INE148I07YM4: INCONSISTENT_SCHEDULE (full redemption)
  excluded INE540P07400: INCONSISTENT_SCHEDULE (face value)
  excluded INE540P07418: NO_CASH_FLOWS
  excluded INE549K07IV3: INCONSISTENT_SCHEDULE (face value)
  excluded INE658F08433: INCONSISTENT_SCHEDULE (face value)
  excluded INE658F08490: INCONSISTENT_SCHEDULE (face value)
  excluded INE939X07275: INCONSISTENT_SCHEDULE (full redemption)

All compared bonds

| Method | n | Mean abs error (bp) | Median abs error (bp) | Within 1 bp | Within 5 bp |
|---|---|---|---|---|---|
| XIRR, T+0 | 51 | 23.51 | 0.41 | 73% | 88% |
| XIRR, next weekday | 51 | 23.53 | 0.35 | 69% | 90% |
| XIRR, next business day | 51 | 23.68 | 0.38 | 69% | 88% |
| XIRR, T+0, price taken as dirty | 51 | 55.82 | 16.37 | 20% | 31% |
| Street yield, T+0 | 51 | 59.32 | 43.28 | 8% | 14% |

Core: bonds within 5 bp of BSE under at least one settlement rule

| Method | n | Mean abs error (bp) | Median abs error (bp) | Within 1 bp | Within 5 bp |
|---|---|---|---|---|---|
| XIRR, T+0 | 46 | 0.63 | 0.34 | 80% | 98% |
| XIRR, next weekday | 46 | 0.67 | 0.29 | 76% | 100% |
| XIRR, next business day | 46 | 0.89 | 0.35 | 76% | 98% |
| XIRR, T+0, price taken as dirty | 46 | 38.03 | 16.27 | 20% | 33% |
| Street yield, T+0 | 46 | 38.77 | 43.14 | 9% | 15% |

Pairwise on the core (bonds where the first rule is closer : the second is closer)
  T+0 vs next weekday: 23 : 21
  T+0 vs next business day: 28 : 17
  next weekday vs next business day: 31 : 15

T+0 against next weekday, |difference| in bp: median 0.05, max 2.73

Outliers (more than 5 bp from BSE under every settlement rule)
  INE0LWH07146 coupon 14.0000 WAP 100.0 BSE 14.27 XIRR T+0 14.9296 (+66.0 bp)
  INE0N5S07052 coupon 11.0000 WAP 99.57 BSE 13.2 XIRR T+0 12.6113 (-58.9 bp)
  INE385W07075 coupon 10.0000 WAP 99.22 BSE 11.4 XIRR T+0 11.0373 (-36.3 bp)
  INE735W08079 coupon 11.7500 WAP 104.25 BSE 11.06 XIRR T+0 11.3157 (+25.6 bp)
  INE918K07QV3 coupon 0.0000 WAP 99.45 BSE 10.0 XIRR T+0 0.1692 (-983.1 bp)
```

## Face value convention (output of `face_value_check.py`)

```
INE04VS07396 nsdl face/issue (100000.0, 100000.0) past partials 1 last newFaceVal 66667 bhav FACE ['66667.00'] sample close 72000.00 redemption total 99999.0
INE06WU07064 nsdl face/issue (100000.0, 100000.0) past partials 9 last newFaceVal 33333.36 bhav FACE ['16666.68', '25000.01'] sample close 18089.00 redemption total 100000.0
INE08KJ07134 nsdl face/issue (100000.0, 100000.0) past partials 1 last newFaceVal None bhav FACE ['50000.00'] sample close 50079.45 redemption total 100000.0
INE0BNQ07154 nsdl face/issue (60000.0, 100000.0) past partials 2 last newFaceVal None bhav FACE ['40000.00', '60000.00'] sample close 32000.00 redemption total 100000.0
INE0IX207171 nsdl face/issue (25000.03, 100000.0) past partials 9 last newFaceVal 25000 bhav FACE ['25000.03'] sample close 25571.50 redemption total 99999.96
INE0IX207189 nsdl face/issue (25000.0, 100000.0) past partials 8 last newFaceVal 33333.33 bhav FACE ['33333.33'] sample close 34132.02 redemption total 99999.96
INE0NES07246 nsdl face/issue (10000.0, 10000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 375.00 redemption total 10000.0
INE104W07260 nsdl face/issue (10000.0, 10000.0) past partials 1 last newFaceVal 7500 bhav FACE ['5000.00', '7500.00'] sample close 2100.00 redemption total 7500.0
INE148I07ND6 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['200.00', '400.00'] sample close 217.00 redemption total 1000.0
INE148I07NG9 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 430.20 redemption total 1000.0
INE148I07NW6 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 413.00 redemption total 1000.0
INE148I07OT0 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 403.00 redemption total 1000.0
INE148I07PT7 nsdl face/issue (700.0, 1000.0) past partials 3 last newFaceVal 700 bhav FACE ['700.00'] sample close 1000.00 redemption total 1000.0
INE148I07QK4 nsdl face/issue (333.34, 1000.0) past partials 2 last newFaceVal 333.34 bhav FACE ['333.34'] sample close 389.98 redemption total 1000.0
INE148I07QR9 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 465.00 redemption total 1000.0
INE148I07QX7 nsdl face/issue (571.42, 1000.0) past partials 2 last newFaceVal 714.28 bhav FACE ['571.42', '714.28'] sample close 562.20 redemption total 1000.0000000000001
INE244L07283 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 449.00 redemption total 1000.0
INE244L07523 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 395.00 redemption total 1000.0
INE244L07556 nsdl face/issue (400.0, 1000.0) past partials 3 last newFaceVal 400 bhav FACE ['400.00'] sample close 423.66 redemption total 1000.0
INE296Q07076 nsdl face/issue (100000.0, 100000.0) past partials 6 last newFaceVal 50000 bhav FACE ['41666.69', '50000.00'] sample close 17100.00 redemption total 99999.96
INE385W07059 nsdl face/issue (75000.01, 100000.0) past partials 3 last newFaceVal None bhav FACE ['75000.01'] sample close 65600.00 redemption total 99999.96
INE540P07343 nsdl face/issue (1000000.0, 1000000.0) past partials 2 last newFaceVal 500000 bhav FACE ['250000.00'] sample close 230000.00 redemption total 6460000000.0
INE540P07384 nsdl face/issue (1000000.0, 1000000.0) past partials 2 last newFaceVal 500000 bhav FACE ['500000.00'] sample close 515200.00 redemption total 4939000000.0
INE540P07467 nsdl face/issue (1000000.0, 1000000.0) past partials 2 last newFaceVal 500000 bhav FACE ['500000.00'] sample close 515000.00 redemption total 4360000000.0
INE572J07778 nsdl face/issue (87500.0, 100000.0) past partials 3 last newFaceVal 62500 bhav FACE ['50000.00', '62500.00'] sample close 68890.00 redemption total 100000.0
INE859C07220 nsdl face/issue (100000.0, 100000.0) past partials 1 last newFaceVal 50000 bhav FACE ['50000.00'] sample close 50779.29 redemption total 100000.0
INE911L07147 nsdl face/issue (100000.0, 100000.0) past partials 4 last newFaceVal 7692.31 bhav FACE ['61538.46', '69230.77'] sample close 50000.00 redemption total 100000.02999999998
bonds with a partial redemption before their first trade in the files: 27

Ratio of the redemption total due after the trade date (record date after it) to the bhavcopy face value, per traded bond and day
bond-days 4782 median 1.0 share within 0.99-1.01 0.853 share within 0.5-5 0.9762
  outside band INE039A09OH9 2026-10-29 face 5000.00 ratio 10.0
  outside band INE039A09OX6 2026-11-12 face 5000.00 ratio 10.0
  outside band INE05F407EA2 2026-10-28 face 1000.00 ratio 0.014
  outside band INE0LWH07153 2026-12-08 face 100000.00 ratio 0.012
  outside band INE511C07706 2026-10-28 face 1000.00 ratio 0.008
  outside band INE519Q08178 2026-10-28 face 100000.00 ratio 0.009
  outside band INE530B08094 2026-11-17 face 1000.00 ratio 100.0
  outside band INE530B08110 2026-11-17 face 1000.00 ratio 200.0
  outside band INE540P07269 2026-12-03 face 1000000.00 ratio 5292.0
  outside band INE540P07343 2026-11-17 face 250000.00 ratio 6460.0
  outside band INE540P07384 2026-10-28 face 500000.00 ratio 4939.0
  outside band INE540P07400 2026-11-19 face 1000000.00 ratio 4939.0
  outside band INE540P07467 2026-12-03 face 500000.00 ratio 4360.0
  outside band INE540P07475 2026-12-02 face 1000000.00 ratio 4360.0
  outside band INE540P07483 2026-11-19 face 1000000.00 ratio 4360.0
  outside band INE549K07DN1 2026-10-28 face 1000.00 ratio 0.016
  outside band INE549K07IV3 2026-10-28 face 1000.00 ratio 10.0
  outside band INE658F08433 2026-11-11 face 100000.00 ratio 21429.0
  outside band INE658F08458 2026-10-23 face 100000.00 ratio 21429.0
  outside band INE658F08482 2026-10-27 face 100000.00 ratio 21429.0
  outside band INE658F08490 2026-10-27 face 100000.00 ratio 21429.0
  outside band INE818W08115 2026-11-23 face 100000.00 ratio 5000.0
  outside band INE848E07534 2026-11-11 face 1000.00 ratio 3360700.0
```

## Reading

- **Clean price plus accrued interest, and XIRR, are confirmed.** On the 46 core bonds the XIRR of the clean price plus accrued interest is within 1 bp of BSE's yield for 76–80% of bonds and within 5 bp for 98–100%, median 0.29–0.35 bp, inside BSE's rounding. The price taken as dirty misses by a median of 16 bp, and the street yield by 43 bp: BSE's figure is an annual-effective XIRR.
- **The settlement rule is not identifiable from this day.** T+0 and next weekday are each closer for about half the core bonds (23 : 21) and differ by a median of 0.05 bp. Next business day is worse (15 : 31 against next weekday). Next weekday, the owner's answer 7, is kept: the only rule with every core bond within 5 bp.
- **BSE's face value is the outstanding face value.** For the 27 traded bonds whose NSDL schedule shows a partial redemption before their first trade in the files, the bhavcopy `FACE VALUE` is the reduced value (for example ₹400 on a ₹1,000 issue after three partial redemptions), and it steps down within the period as further partials fall due. Over all 4,782 traded bond-days, the redemption total still due for the buyer divided by the bhavcopy face value has a median of 1.000; 85% lie within 1% and 97.6% within 0.5 to 5. So the face-value check compares the kept redemptions with the summary's face value, never the issue's total.
- **The schedule rules hold on real data.** Two bonds whose NSDL schedules label each instalment "Full Redemption" (`INE03K307215`, `INE1VXE07023`, about half the face value each) match BSE within 0.5 bp. NSDL's final due date differs from the instrument's redemption date by one day for three bonds (`INE01HV07593`, `INE01HV07627`, `INE658F08110`), all within 0.5 bp of BSE, so the date check allows 14 days. Refused: the unit mismatch `INE549K07IV3` and three issue-total schedules (face value); `INE062A08314`, a perpetual (redemption date 31 Dec 9999) whose schedule redeems at a call date, which BSE yields to; `INE148I07YM4`, `INE08XP07530` and `INE939X07275` (full redemption).
- **Remaining outliers** (5 of 51): `INE918K07QV3`, a zero-coupon bond issued at ₹96,500 whose NSDL redemption is ₹1,00,000 while BSE's 10% at 99.45 implies a premium NSDL does not list (a wrong yield inside the range; tech debt); `INE0LWH07146`, `INE0N5S07052`, `INE385W07075`, `INE735W08079` at 26–66 bp, unexplained (possibly a call date or another schedule at BSE).
- **Limits:** one trading day of `icdm` (the archives hold no other); `icdm` reports a different trade population from the `fgroup` bhavcopy the service reads, whose prices are taken to follow the same convention.
