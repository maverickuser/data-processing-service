# Requirement: say why a bond has no yield

Approved by the owner (G1, 2026-12-25).

- AC-1: every bond with no yield reads "Not applicable" in the list and on the bond page.
- AC-2: each has an info mark, usable by mouse, keyboard, touch and screen reader, giving the specific reason.
- AC-3: the service returns the reason text; the site renders it and computes nothing.
- AC-4: the text comes from deterministic rules on stored data (none written per bond), with a safe generic sentence per reason code. Causes covered: yield above 50%, price above all remaining payments, price seemingly including interest but unproven, dates without amounts, no schedule, no future payments, perpetual, record date passed, and the schedule contradictions the code can detect.
- An honest reason is preferred to a plausible number. No yield figure changes.

Non-goals: making more bonds show a yield (other decisions), a stored reason, per-bond wording.
