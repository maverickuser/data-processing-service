# derived-repayments: requirement (owner, approved 2026-12-25)

Fix bonds with no yield where the figure is provable from published data; each derived figure is explained by an info mark.

- N1: repay the face value at maturity. N2: principal inside an interest row. N3: instalments read from falling interest, only where each drop falls on a published repayment date (the variant with no repayment rows is excluded).
- No wrong derivation on the validation against published principal, or the reason why not. A bond whose stored face value contradicts the interest (`INE03K307140`) is not repaired.
- Includes the redemption-units design ([requirement](requirement-redemption-units.md), decision 0034); its open questions take the conservative option.

Scope narrowed on review (2026-12-25, coordinator): N1, and N2 only where the final interest row holds the whole remaining principal. N3 and any principal search are not built.
