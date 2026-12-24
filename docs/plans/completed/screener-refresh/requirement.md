# Requirement: screener-refresh

After the manual yield recompute, the bond list must show the same yield as the bond page without
waiting for each Lambda environment's screener copy to age out (up to 60 minutes).

Recommended approach from the 24 Dec analysis (to be confirmed by design): a one-row data-generation
counter; the recompute increments it after each invocation's commits; `ScreenerCopyHolder` checks it at
most once per 30 s per environment and reloads when it changed.

## Acceptance criteria
- AC-1: after a committed recompute, every environment reloads its copy on its next list request at least 30 s later.
- AC-2: when the counter is unchanged there is no extra reload; existing 60 min age behaviour stays.
- AC-3: if reading the counter fails, the request is still served from the copy.
- AC-4: warm-up honours the counter.
- AC-5: a recompute run that commits nothing does not change the counter.

## NFR targets
- At most one counter read per environment per 30 s; no alarm; a structured log on a counter-triggered reload and on a read failure.
- List matches the bond page within about 90 s (30 s check plus 60 s CDN). Mismatch during a running batch is accepted.
- Least-privilege grants only. No web change. No API change.

## Out of scope
NSDL and bhavcopy publications triggering a reload; checking on every request; force-flag warm-up.

## Owner decisions (24 Dec 2026)
Only the manual recompute triggers the reload; about 90 s lag accepted.

## Constraints
- Migration numbering: yield-near-maturity N-1 also plans V18. Whichever merges first takes V18.
- Decision record must amend 0011; LLD 20.6, 20.9, 20.10, 23.5, 24.8 are affected.
- Never merge or deploy while a recompute or reprocess runs; migration needs lock_timeout.
