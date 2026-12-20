# 0019 — NSDL's spelling of a public sector issuer

Date: 2026-12-20
Status: accepted (the owner asked for a quick fix after the bond-page-data analysis found it)

## Context

The screener derives `GOVERNMENT_PSU` only from an `issuer_ownership_type` of exactly `PSU` (LLD 20.6). NSDL's isin-details files send `Public Sector Undertaking (PSU)` instead: of 819 files fetched on 2026-12-20, 69 had that value, 669 `Non PSU` and 81 none; none had a bare `PSU`. So every public sector bond, such as Rural Electrification Corporation's `INE020B07HP8`, is listed as `NON_PSU`, and the issuer type filter's Government/PSU choice matches nothing.

## Decision

`IssuerType.forOwnershipType` reads the stored value trimmed, with runs of whitespace as one space and in any letter case, and returns `GOVERNMENT_PSU` for `PSU` or `Public Sector Undertaking (PSU)`. Every other value stays `NON_PSU` and null stays `NOT_KNOWN`. The match is exact, never a substring, so `Non PSU` cannot match.

## Consequences

No migration, contract or OpenAPI change: the stored values are unchanged and the derivation runs when the copy loads, so the fix shows within one copy refresh of the deploy. LLD 20.6's table and U-SCR-14 cover the new spelling.
