# Bond yield (YTM): requirement

Status: approved at gate G1 on 2026-12-20; amended by the owner's design-time decisions of 2026-12-20 (marked "owner, 2026-12-20"). Lead repository: data-processing-service. Also changes bond-screener-web. data-fetch-service is not changed.

## Requirement

For every bond in BSE's daily debt bhavcopy, data-processing-service computes a yield to maturity when it processes the bhavcopy, from that day's price and the bond's NSDL cash flows, and stores it with its inputs. NSDL data often arrives after the bhavcopy and can change later, so a bond's stored yields are recomputed whenever its NSDL cash flows change. The read API returns the yield; the web only renders it.

- **Main figure, "YTM":** XIRR: actual/365 day count, annual compounding, on the dirty price (clean price plus accrued interest) at settlement. (Owner, 2026-12-20: SEBI's circulars do not prescribe XIRR; it is this design's choice, and the site says "YTM, worked out as XIRR" without claiming SEBI prescribes it.)
- **Street yield,** in the bond details: the ISMA (Bloomberg YAS-style) yield, compounded at the coupon frequency.

## Decisions (answered 2026-12-20)

| # | Question | Answer |
|---|---|---|
| 1 | Convention | XIRR as the main figure, plus the street yield in the details |
| 2 | Old prices | Shown, with their date |
| 3 | Price basis | BSE prices are clean; dirty = price + accrued interest. Design confirms this against BSE or SEBI text |
| 4 | Price used | The headline yield uses the close (the price the page shows). A yield on VWAP (turnover ÷ volume) is stored and shown in the details. The bhavcopy has no WAP column |
| 5 | Missing future amounts | No yield; the page says why ("not yet published by NSDL"). Never an estimate |
| 6 | Where shown | Bond page key figure and details, plus a sortable list column. Slider, "Yield 10% or more" preset and median are a follow-up |
| 7 | Settlement | Next weekday after the trade date; exchange holidays are ignored and recorded as tech debt |
| 8 | Call and put options | Yield to maturity only. Once the `bond-page-data` feature serves option dates (on the bond details response), the page flags "callable on D" under the YTM key figure |
| 9 | Extreme values | Search −99% to +1,000%. A converged value outside −5% to 50% is stored but shown as "Unusual price", never as a figure. A value that does not converge is never shown |
| 10 | Scope | Separate from `bond-page-data` (industry, issuer type, options and other fields), which runs in parallel |

Defaults taken without a question (each can be changed at G1):

- **Floating and step-up coupons:** only NSDL's published per-payment amounts are used, which already include any step-up. No NSDL contract change.
- **Numerics:** our own BigDecimal solver (bracketed Newton with bisection), with no `float`/`double`, as the repository requires. Checked against QuantLib and a second independent XIRR library (`pyxirr`), values generated offline for tests (owner, 2026-12-20: Excel is not required).
- **Accrued interest:** the next scheduled coupon amount × days since the last coupon ÷ days in the period, with NSDL's amounts. Zero-coupon and cumulative bonds accrue nothing.
- **History:** a yield for every stored BSE summary in the 12-month window. A one-off recompute, run by the owner after deploy, fills past days; it can be rerun safely.
- **Wire format:** full precision stored. The API sends a percent with 2 decimals plus the exact value.
- **Alarms:** failures to compute are data conditions, counted in a metric. Superseded by the owner, 2026-12-20: an unexpected error in one bond's calculation is contained to that bond (reason "calculation error") and raises an alarm; a database failure still fails the job.

## Acceptance criteria

1. **AC-1:** Each accepted BSE summary (isin, trade date) has one stored yield record, written in the same transaction as the summary. The record holds:
   - the XIRR, the street yield and the VWAP yield;
   - the price used, accrued interest, dirty price and settlement date;
   - the compounding the street yield used;
   - a status and reason;
   - the calculation version and when it was computed.
2. **AC-2:** When an NSDL publish changes a bond's cash flows, coupon or redemption data, every stored yield of that bond in the window is recomputed in the same transaction.
3. **AC-3:** Reprocessing a bhavcopy gives identical yields. An older file processed late does not change any other day's yield.
4. **AC-4:** The XIRR matches QuantLib (Actual365Fixed, annual compounding) and `pyxirr` within 1e-6, as a decimal yield (owner, 2026-12-20: established libraries replace Excel `XIRR` as the oracles; production keeps our own BigDecimal solver). The fixtures cover:
   - monthly, quarterly, half-yearly and annual coupons;
   - cumulative and zero-coupon bonds;
   - partial redemptions;
   - ex-interest trades;
   - deep-discount and premium prices;
   - real bonds from the 13 Oct–18 Dec bhavcopies.
5. **AC-5:** The street yield matches QuantLib (ActualActual ISMA, compounded at the frequency) on the same fixtures. A bond paid only at maturity compounds annually. An irregular schedule gets no street yield.
6. **AC-6:** When no yield can be computed, the record says why. The reasons are a fixed list:
   - no price;
   - matured;
   - no NSDL cash flows yet;
   - missing future amounts;
   - inconsistent schedule (for example a duplicate moved payment);
   - not converged;
   - out of range;
   - irregular schedule, for the street yield only (owner, 2026-12-20);
   - calculation error, when an unexpected error in one bond's calculation is contained (owner, 2026-12-20);
   - not yet computed.

   The API sends `null` and the reason, never 0.
7. **AC-7:** A coupon whose record date is on or before settlement belongs to the seller. It is left out of the cash flows, and accrued interest restarts from it.
8. **AC-8:** The bond page shows YTM as a key figure with its price date, and the street yield and VWAP yield in the details, or the reason when there is none. The list has a YTM column that sorts; bonds without a yield sort last. The web does no arithmetic. The guards that forbid "yield" in the API and web are replaced by tests of the new fields.
9. **AC-9:** A one-off recompute fills yields for every stored summary. It can be rerun, and resumed.
10. **AC-10:** A metric counts yield computations by outcome. Logs carry the job ID and counts, and for a calculation error the ISIN, never prices. An alarm fires on any calculation error (owner, 2026-12-20).

## Non-functional targets

- **Processing:** about 450 bonds a day, so the yield adds under 2 seconds to a bhavcopy job. The recompute for one NSDL publish takes under 1 second. (Amended 2026-12-21 by the owner: the gated budgets are 3 seconds and 1.5 seconds, after GitHub runners measured 1,966 to 2,005 ms and 1,041 to 1,044 ms; the LLD 24.6 records it.)
- **Read:** the screener's existing targets hold (p95 ≤ 300 ms, p99 ≤ 800 ms), and the copy load stays within its 10-second statement timeout.
- **Correctness:** golden-value tests as in AC-4 and AC-5. Unit line coverage stays above 95%.
- **Failure isolation** (owner, 2026-12-20): an unexpected error computing one bond's yield never fails the bhavcopy or NSDL publication; it is stored as "calculation error", counted, logged with the job ID and ISIN, and alarmed. Database failures fail the job as before.
- **Compatibility:**
  - The read API goes to 1.8.0, an additive change.
  - The migration is additive.
  - The rollout order is data-processing-service, then the recompute run by the owner, then web.
  - Before the recompute, the fields are `null` with reason "not yet computed".
- **Security:** no new secrets or routes. The recompute is an internal invocation, not an HTTP route.

## Out of scope

- Yield to call, put or worst.
- Estimating missing amounts.
- An exchange holiday calendar.
- BSE's own yields from its icdm file, which may be used offline as a test cross-check only.
- The slider, preset and median.
- Any NSDL contract change.
- The other bond-page fields, which belong to `bond-page-data`.

## To confirm during design (G2)

- BSE debt-segment prices are clean, and settlement is T+1. Quote the BSE or SEBI text.
- SEBI's yield rules: NCS master circular (SEBI/HO/DDHS/DDHS-PoD/P/CIR/2025/0000000137, 15 Oct 2025), chapter XXII. Circular SEBI/HO/DDHS/DDHSPOD1/P/CIR/2025/72 (13 May 2025) says cash-flow dates are the scheduled due dates, not adjusted for the day count convention. Day count is Actual/Actual under the NCS Regulations.
- These past decisions say "no yield" or "computed at read time only" and need superseding records:
  - data-processing-service decision 0016;
  - LLD 20.12;
  - the U-SCR-07 guard;
  - web decision 0013;
  - the web guards U-WEB-12 and U-WEB-15.
