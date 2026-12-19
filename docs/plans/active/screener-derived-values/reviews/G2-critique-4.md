# G2 design critique, round 4 (after the owner's G2 approval with answer G2-R2)

Critic: feature-flow:design-critic. Date: 2026-12-19.
Material: DPS at `2368116` and web at `4f2ad57`, both with uncommitted design changes. The review was read-only.

Verdict: **not clean.** F1 is required.

The new rule chain in LLD 20.12 (a full redemption gives ₹0 only on a matured row, otherwise the chain falls through) was checked against `CashFlowScheduler` and the copy's `matured` flag (`redemption_date < asOfDate`), and is correct. Its edge cases are correct: a full redemption due exactly on the as-of date is passed over; a moved full redemption falls through. The web side (sentence 0 chosen by `bond.matured` alone) is consistent. Every approval claim is backed by the record.

| ID | Label | Finding | Fix |
|---|---|---|---|
| F1 | required | DPS testing-strategy U-SCR-18 (line 182) and HLD §4.1 (line 44) still describe the old `FaceValueAtAsOf`. | Restate both with `partialValue`, `lastPartialOn` and `fullRedemptionOn`, and add the U-SCR-18 cases. |
| F2 | suggestion | The matured-row edge cases are not named: one with partial redemptions but no full redemption, and one with no full redemption on record. | Add two U-SCR-22 cases and an LLD 20.12 bullet. |
