# 0048 — Join a source record that a line break split in blank padding

Date: 2027-01-02
Status: accepted (owner). Amends the all-or-nothing cell count rule of LLD 5.1. (0046 and 0047 are bond-screener-web decisions.)

## Context

BSE's bhavcopy of 30 December 2026 has one record, `INE0LWH08011`, with a bare carriage return inside the blank padding after its coupon rate. The parser ends a record there, as at CRLF or LF. The line ends one cell short and the next line is blank padding and a comma. One wrong cell count rejects the whole file, so none of that day's prices was stored.

## Decision

- A short record is joined with the next record when that one is short too, starts with a blank cell, and the two make exactly the header's cell count (the split cell counts once).
- Any other record with a wrong cell count still rejects the whole file. So does a record split into three when the middle part has text or a separator; a blank line between the halves is skipped, as anywhere.
- The rule holds for every CSV contract. Contract versions do not change: no field or value is read differently.
- Each file with a joined record logs a warning with the count, never the record's values.

## Consequences

- Only blank text moves between cells, so a joined record has the values BSE wrote.
- The rule relies on the fetch service, which checks that every CRLF or LF line has the same cell count before it delivers a file. Without that check, two damaged neighbours could be joined when the second has no security code and their cell counts happen to fit.
- A file rejected before this decision is stored by a forced rerun (`force: true`) of its fetch event once this is deployed. A bond new that day also needs a forced `daily-icdm` rerun afterwards (LLD 26.1).
