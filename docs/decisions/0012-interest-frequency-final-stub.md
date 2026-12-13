# 0012 — A short final interest period keeps a bond's interest frequency

Date: 2026-12-13
Status: accepted

## Context

The screener showed ICL FINCORP `INE01CY077B7` as `interestFrequency: OTHER`. NSDL says it pays "Twelve times a year": its interest `due_date`s are the 1st of every month from 2024-01-01 to 2026-12-01, then a final interest date at the full redemption on 2026-12-14.

The rule of LLD section 20.6 read the up to 5 dates from the latest one on or before the as-of date. Near maturity that list shrinks to the end of the schedule. From about 2026-11-02 the gaps were 30 and 13 days, which have no strict majority. On 2026-12-13 they were a single 13-day gap, which fits no window. Both gave `OTHER`, although the row had loaded its last 5 dates all along. Any bond with a short final period was mislabelled the same way in its last months.

The owner chose a look-back to the last dates plus a rule that sets the final stub aside.

## Decision

- A row that is not matured classifies its last 5 dates, as a matured row already did, when its dates from the as-of date reach the end of the schedule (their last date is the last of the last 5 dates) and that last date is after the as-of date. The last 5 dates then contain the dates from the as-of date. A row whose loaded interest dates all fall on or before the as-of date (its schedule ended, or it has no redemption date) keeps the dates from the as-of date, so with one date it stays `OTHER`, as before; this includes a bond on its redemption day (the owner's decision in review).
- When the classified dates end on the redemption date, and the final gap is shorter than the window of the class holding a strict majority of the other gaps, the frequency is that class. Otherwise the strict-majority rule over all the gaps is unchanged.
- `AT_MATURITY` is unchanged.

The stub is set aside only when it is shorter than the other gaps' class (below its window's lower bound), not whenever it fits no window. This is the narrower rule:

- a long final period, such as 45 days after monthly gaps, is not a stub and stays in the majority rule;
- a schedule whose other gaps have no majority class has nothing to compare the final gap with, so irregular schedules stay `OTHER`;
- a 30-day final period after quarterly gaps, which happens to fit the monthly window, is still read as a quarterly stub.

## Consequences

- LLD section 20.6 states the look-back and the short-final-period rule with examples; section 20.9 says that statement 3's last 5 dates serve both matured rows and rows at the end of their schedule.
- No SQL, migration, contract or OpenAPI change: statement 3 already loads the last 5 dates for every row, and the redemption date comes from statement 1. The read OpenAPI does not describe the rule.
- A copy loaded after the release reclassifies affected bonds; copies refresh within 60 minutes. Rows in their last months with a short final period move from `OTHER` to their periodic class, and filter counts change with them.
- The look-back reads up to 4 gaps before the end of the schedule, so it can also move a row the other way: from a periodic class to `OTHER`, or to an older class. A short first period (2026-02-19, 2026-03-31, 2026-06-30, redemption 2026-06-30, as of 2026-05-01) was `QUARTERLY` and is now `OTHER`; monthly dates to 2026-06-01 then one date at redemption on 2026-09-01, as of 2026-07-01, was `QUARTERLY` and is now `MONTHLY`. Both are pinned in U-SCR-14.
- The stub rule needs the final interest date to equal the redemption date exactly; one moved to the next business day while the other is not does not qualify (recorded in LLD 20.6 and the tech-debt list).
- Tests: U-SCR-14 and I-SCR-08 are extended.
