# Requirement addendum: schedule amount fixes (same feature, calculation version 3)

Status: G1 passed 2026-12-24 under the owner's standing approval ("be on auto approval for all requirements unless there are specific questions"; "we need to fix whatever can be fixed"; "do the right thing and be able to explain it"). Recommended options taken; no owner-level question left open. Ships with the partial-as-final rule in calculation version 3, one decision record, one recompute; may be its own PR stacked on the partial-as-final PR.

## (a) Final repayment with no principal: an honest reason

In about 22 bonds the kept redemptions total far below the face value (0.1% to 10%): NSDL's "Full Redemption" holds only the last coupon (INE05F407EK1: ₹8.74 on ₹1,000). Computing from it would treat the principal as never repaid and give a wrong, very negative yield.

- AC-A1: When every kept amount is known and the kept redemption total is below 0.5 × the summary's face value, the reason is `MISSING_FUTURE_AMOUNTS` ("Not yet published"), not `INCONSISTENT_SCHEDULE`. Examples: INE05F407EK1, INE0IID07801, INE0LWH07153, INE519Q08178, INE07HK07825, INE03K307140. No new enum, no OpenAPI or web change.
- AC-A2: The check runs after the partial-as-final promotion and the date and kind checks; INE296Q07100 (total equals face) is unaffected.

## (b) Issue-level amounts: scale to one bond only when it can be proven

About 36 bonds carry NSDL amounts for the whole issue (redemption total over 5 × face).

- AC-B1: k = kept redemption total ÷ the summary's BSE face value. Scale only when k is a whole number above 1, every kept redemption ÷ k is exact to the paisa, and the first kept coupon ÷ k is within ±5% of face × coupon rate ÷ payments a year (coupon rate: `YieldInputs.couponRate`, added by D-2a5; null or zero means no scaling). Coupons are not required to divide exactly, because issue-level interest is rounded to the rupee. Then every kept amount is divided by k and the bond runs every existing check again. Examples that compute: INE540P07475 (k 4,360), INE658F08458 (k 21,429), INE848E07567 (k 2,536,237), INE134E07562 (k 100).
- AC-B2: Bonds whose interest is already per bond while the redemption is issue-level are never scaled and stay refused (the coupon check fails): INE039A09OX6, INE039A09OH9, INE818W08115, INE818W08123, INE0LWH07179, INE549K07IV3, INE836B07857.
- AC-B3: Zero- or no-coupon bonds (INE530B08110, INE321N07418) and bonds with a non-whole k or incoherent interest (INE538L07528, INE179P07548) stay refused.
- ~~AC-B4~~ Dropped at design review round 1 (orchestrator, owner principle "an honest reason over a plausible number"): a scaled schedule must keep a kept `FULL_REDEMPTION` and is never promoted by the partial-as-final rule, because after scaling the sum-to-face test proves nothing. It costs no bond on the 2026-12-24 snapshots.
- Design note (conflict with AC-S1): scaling at any whole `k` above 1 would change bonds that compute today with a total of 2 to 5 times face, against AC-S1. The design scales only above 5 (the band's limit). On the 2026-12-24 snapshots two version 2 `AVAILABLE` bonds have a whole `k` of 2 (`INE01CYA7138`, `INE01CYA7443`) and neither passes the exact-redemption and coupon proofs, so no bond is lost by the narrowing.

## Shared

- AC-S1: Bonds that compute today get identical figures (every existing fixture entry is byte-identical except the added `couponRate` field and `INE540P07400`, `INE658F08433`, `INE658F08490`, which now compute; see AC-7).
- AC-S2: Yield log lines carry counts of records computed with scaled amounts and of records given the low-total reason (counts only).
- AC-S3: NSDL stored data and the bond page are unchanged; showing per-bond amounts on the page is a follow-up (tech-debt).
- AC-S4: After the recompute, `INCONSISTENT_SCHEDULE` falls by about 23 for (a) and about 27 for (b) (exact-rule simulation at design review, 2026-12-24, ISIN lists in [simulated-isins.md](simulated-isins.md); the first estimates were 22 and 25), on top of about 35 for the partial-as-final rule; no bond moves to `CALCULATION_ERROR`.
- Docs: LLD 24.2 (amounts are per bond, except proven issue-level schedules) and 24.3 step 5.5 (issue totals refused) are amended; the decision record explains the reversal of the earlier "issue totals are refused" rule.

Evidence and simulations: lists in [simulated-isins.md](simulated-isins.md); the simulation scripts were not kept.
