# Requirement: screener derived values (gap analysis B2 to B6)

Feature slug: `screener-derived-values`. Lead repository: data-processing-service (DPS). Consumer: bond-screener-web (web).
Source: the bond screener gap analysis, section B (https://claude.ai/artifact/88jRoM3KeasPsqFsFxHKyT). Bucket A shipped in DPS decisions 0013 to 0015 and web decisions 0004 to 0009.

## Restated requirement

The screener API returns five more values that are derived from stored data, and the site renders them without calculating anything:

- **B2:** a bond's outstanding principal (face value) on the as-of date;
- **B3:** "You pay", "Total you receive" and "You earn" for the requested number of bonds, plus the values behind an "In plain words" summary;
- **B4:** a thin-trading warning when the bond had no trades in the 3 months up to the latest trade date;
- **B5:** the price's age in days on the How to buy card. The list's stale-data banner age also moves from the browser to the API;
- **B6:** liquidity statistics under the volume chart: days traded out of market days, the longest stretch with no trades, and the last trade.

B1 (yield to maturity) is deferred and out of scope.

## Decisions taken at G1 (owner answers, 2026-12-18)

| # | Question | Answer |
|---|---|---|
| Q1 | Where the values appear | Only on `GET /v1/screener/bonds/{isin}` and `GET /v1/screener/bonds/{isin}/volumes`. The stale-banner age and flag go at the top level of `GET /v1/screener/bonds` and `GET /v1/screener/facets`. No list-row field and no change to the copy load. |
| Q2 | "N days ago" | Whole calendar days from the date to the copy's `asOfDate` (Asia/Kolkata), as the banner counts today. The price-age line is always shown. The API also sends `priceStale` (age more than 7 days, the banner's rule), so the site compares nothing. |
| Q3 | B6 window | The chart's selected scope (BOND or ISSUER) and period, the same window as the bars. For ISSUER, a market day counts as traded when any of the issuer's bonds traded. The longest gap is counted in market days, and a gap still open at the window's end counts. |
| Q4 | "You pay" / "You earn" | Last close price × quantity, with no accrued interest, labelled "about". "You earn" = total received − you pay. Both are null when there is no price or when the cash-flow total is unknown. |
| Q5 | B2 source when NSDL has nothing | Use the latest `new_face_value` of a partial redemption due on or before `asOfDate`. Otherwise use NSDL `original_face_value`. Otherwise **fall back to the BSE bhavcopy face value** of the latest summary. The response says which source was used. |
| Q6 | Wording | The design drafts every sentence: the "In plain words" summary, the price-age line and the thin-trading line, in decision 0008's style ("Today, you pay about …"). The owner approves the wording at G2. The API sends values, and the site holds the sentence templates. |
| Q7 | Other browser arithmetic | Out of scope: "N months / Y.Y yrs left", the "% rated A or better" ratio, and the restricted-issue threshold in How to buy. These are recorded as web tech debt for a follow-up. |
| Q8 | B6 "last trade" | The last market day in the window with units greater than 0. Null when nothing traded in the window. |

Already decided before G1: the browser does no calculation of any kind, so the API returns every final value, quantity products and day counts included. Every value is computed at read time. There is no new table, no migration and no precompute on the write path. Every merge to `main` deploys in both repositories.

## Decisions taken at G2 (owner answers, 2026-12-19)

| # | Question | Answer |
|---|---|---|
| G2-Q1 | Matured or fully redeemed bonds | Values are kept: `youPay`, `youReceive` and `youEarn` are not nulled. The site adds a sentence that the bond may no longer trade, chosen by `bond.matured` or the `FULL_REDEMPTION` basis the API sends (after G2-R2 the basis implies `matured`, so the site uses `bond.matured`). |
| G2-Q2 | Liquidity statistics of a bond first traded inside the window | Count from the first traded day in the window: `marketDays` and `longestNoTradeDays` exclude the leading run before it; `daysTraded` is unaffected; the response gives `firstTradedDay`. When nothing traded, `marketDays` and `longestNoTradeDays` are the whole window (design, approved at G2 2026-12-19). |
| G2-Q3 | Word forms | Choosing a word form ("1 bond"/"N bonds", "today", "it"/"them") is formatting and allowed in the site. |
| G2-R2 | A full redemption due on or before `asOfDate` for a bond still trading (a moved entry) | Guard on the server: 0 (`FULL_REDEMPTION`) only when the copy row is matured. Otherwise the full redemption is passed over and the chain goes on: a partial redemption due before it still applies, else `original_face_value`, else the bhavcopy face value, else null. |
| G2-OQ-1 | Partial redemption due with no usable `new_face_value` | Fall back to the bhavcopy face value, else null; never `original_face_value`, which that redemption made out of date. |
| G2-OQ-2 | No future payment listed | `youReceive`, `youEarn` and `youGetBack` are null: the total is unknown, not 0. |

## Acceptance criteria

- **AC-1 (B2):** The detail response gives the outstanding face value per bond and its source:
  - the latest `new_face_value` of a `SCHEDULE` partial redemption due on or before `asOfDate`;
  - 0 after a full redemption due on or before `asOfDate`;
  - else `original_face_value`;
  - else the latest bhavcopy `face_value`;
  - else null.

  The site shows it in place of the hard-coded "Not on record".

  Amended at G2 (2026-12-19, G2-OQ-1): a partial redemption due on or before `asOfDate` without a `new_face_value` makes the followed value unknown, so `original_face_value` is skipped for the bhavcopy face value, else null. A negative `new_face_value` is treated the same, so the value is never negative (design, approved at G2 2026-12-19).

  Amended at G2 (2026-12-19, G2-R2): "0 after a full redemption" applies only when the bond is matured; otherwise that full redemption is passed over and the next item of the list applies.
- **AC-2 (B3):** The detail response's cash flows give:
  - `youPay`: close price × quantity, exact decimal;
  - `youReceive`: equal to `totalForQuantity.total`;
  - `youEarn`: `youReceive − youPay`.

  Each is null when any of its inputs is null. The site renders the three rows and the "In plain words" summary from these values and from fields already in the response.

  Amended at G2 (2026-12-19): `youReceive`, and so `youEarn` and `youGetBack`, is null when no future payment is listed (G2-OQ-2); a matured or fully redeemed bond keeps its values, and the site adds a sentence (G2-Q1).
- **AC-3 (B4):** The detail response gives a thin-trading flag and its end date (`latestTradeDate`). The flag is true exactly when the bond's 3M traded volume (LLD 20.6 window) is 0.
- **AC-4 (B5):** The detail response gives `lastTradeAgeDays`, the whole calendar days from the bond's last trade date to `asOfDate`, never negative, and `priceStale` (`lastTradeAgeDays` > 7). Both are null when there is no last trade.
- **AC-5 (banner):** The bonds and facets responses give `latestTradeAgeDays` and `stale`, with the same rule, from `latestTradeDate`. The site renders the stale banner from these alone, and the browser-side age calculation (`src/domain/staleness.ts`) is removed.
- **AC-6 (B6):** The volumes response gives:
  - `marketDays`: distinct trade dates in the window;
  - `daysTraded`: market days with units > 0;
  - `longestNoTradeDays`: the longest run of consecutive market days with no units, including an open run at the end;
  - `lastTradedDay`: null when nothing traded.

  These use the request's scope and period. The chart shows them as a statistics line.

  Amended at G2 (2026-12-19, G2-Q2): the counts start at the first traded day in the window. The response also gives `firstTradedDay` (null when nothing traded). `marketDays` and `longestNoTradeDays` exclude the leading run of market days before `firstTradedDay`; `daysTraded` is unaffected. When nothing traded, `marketDays` and `longestNoTradeDays` are both every market day of the window.
- **AC-7 (contract):** The read OpenAPI goes from 1.4.0 to 1.5.0, adding fields only. The web copy is re-synced, and its generated types and fixtures follow.
- **AC-8 (thin client):** No new web code computes a date difference, sum, product, ratio or comparison of API values. Tests show the site renders exactly what the API sent.

## Non-functional targets

| Area | Target |
|---|---|
| Latency | The existing screener budgets are unchanged (LLD 20.9: p95 300 ms, p99 800 ms from the copy; the detail route's 5-second statement timeout). No new database statement: B2 and B3 use the detail route's existing reads, B4 and B5 the copy row, and B6 the volumes route's existing reads. Load gate I-SCR-15a needs no rerun, because the copy load is unchanged. |
| Data volume | Unchanged: about 10⁴ securities, at most about 250 trade days per window. |
| Caching | Unchanged: `public, max-age=60`, keyed on the full query string. Day counts change only when the copy reloads. |
| Failure behaviour | Unchanged. Unknown inputs give null fields, never a guess and never an error. |
| Logging | No new log line. The request log never carries an ISIN or a parameter value (LLD 20.10). |
| Metrics and alarms | None new. The existing `ScreenerRequest` and `ScreenerLatency` metrics and the per-route 5xx and latency alarms cover the routes. |
| Security / PII | No personal data. No new route, so the origin check and throttles are unchanged. |
| Backward compatibility | Additive OpenAPI minor bump (1.5.0). The web's response shaping ignores unknown fields, so DPS can deploy before the web re-sync. |
| Rollout | DPS first (its merge deploys, and it is safe on its own), then the web re-sync and rendering PRs (each merge deploys the site). No processing contract changes, so no job rerun. |

## Out of scope

- B1 YTM, and any accrued-interest or clean/dirty price handling.
- Values on list rows, and any change to the hourly copy load.
- Moving the other browser arithmetic (time left to maturity, the "% rated A or better" ratio, the restricted-issue threshold). This is web tech debt.
- Filling the list's income for `PART_REPAYMENT` rows from B2.
- Showing a mismatch between NSDL and bhavcopy face values. It is recorded as tech debt.

## Assumptions

- A bhavcopy row exists only for a traded bond, so the latest summary date is the last trade date.
- "Today" is the copy's `asOfDate`, which may lag midnight by up to 60 minutes. That lag is already accepted (LLD 20.6).
- DPS tech debt: a partial redemption that NSDL moved also stays stored under its old date. It can make B2 report a reduction too early, and this is accepted and noted.
- The copy's `PART_REPAYMENT` flag reads both cash-flow categories, while the scheduler reads only `SCHEDULE`. The design must make B2 and that flag agree, or explain why they may differ.
- There is one new decision record in each repository: DPS 0016 and web 0012. (Note at G2, 2026-12-19: web 0010 was taken by #38, compact dismissible notices, and 0011 by #40, the dense filter rail, so the web record is 0012.)
