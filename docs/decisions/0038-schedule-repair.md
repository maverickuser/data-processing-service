# 0038. Repair a payment schedule only where the bond's terms prove it

Date: 2026-12-25. Status: proposed. Calculation version: the next free one at merge (expected 6).

## Context

NSDL's payment rows sometimes contradict the bond's terms (NHAI `INE906B07DF8` lacks its final coupon; REC `INE020B07GX4` pays a full year for 18 days), and the yield follows the rows. The owner decided on 2026-12-25 to repair only what the terms prove, to show no yield for any other mismatch, to explain both, and to leave bonds with incomplete terms as they are ([requirement](../plans/active/schedule-repair/requirement.md)).

## Decision

- NSDL contract v6 stores the terms: rate text, coupon basis, frequency text, day count, step-up and step-down flags, perpetual flag, instrument description, coupon reset text, redemption premium text. Text is parsed by closed patterns; what does not parse is never guessed.
- The rule of LLD section 28 runs on the cash flows the existing checks built. Three repairs: add a missing final coupon, add a missing interim coupon, pro-rate a final short period paid in full. A broken period is `face × rate × days ÷ 365` (366 when 29 February falls in the year from the period's start), rounded half-even to paise. A repair needs the stored coupon rate and the last published full coupon to agree with the stated rate and no reset text; an added coupon takes the record date offset of the bond's published interest, and without one there is no repair. Premium redemptions and schedules with an `OTHER` payment are not checked. Every other disagreement gives `SCHEDULE_DIFFERS_FROM_TERMS`.
- The repair is stored with the yield record (`security_yields.schedule_repair`), never in `security_cash_flows`. The bond page's table applies the stored repair, so its totals use the amounts the yield used.
- The API sends the flags, published amounts and texts; the site computes and words nothing.

## Consequences

Bonds that show a yield today can lose it. Terms reach only bonds whose NSDL files are reprocessed or fetched again; others are unchanged. Generated amounts are rounded to paise, unlike source amounts, which are stored exactly. `INE020B07IG5` and `INE020B07IH3`, whose record dates are wrong, stay "Schedule unclear" until decision 0034. This decision does not wait for 0034 or 0037; each takes a following calculation version when it merges. Repaired accrual and refused days can move a bond's price basis (LLD 26), which recomputes all its records. New contract version, migration, read OpenAPI version and recompute (LLD 28.9).
