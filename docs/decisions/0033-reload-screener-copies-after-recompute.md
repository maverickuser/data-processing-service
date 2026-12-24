# 0033 — Reload the screener copies after a yield recompute

Date: 2026-12-24
Status: accepted (amends the copy lifetime of [decision 0011](0011-live-screener-read-api.md))

## Context

Each read environment keeps its screener copy for up to 60 minutes (decision 0011). The bond details read the stored yield on every uncached request, so after the owner's manual recompute (decision 0020), which rewrites many yields at once, the list can show an older yield than the bond page for up to an hour. The owner decided on 2026-12-24 that only the recompute triggers a reload, and that a lag of about 90 seconds is acceptable ([requirement](../plans/completed/screener-refresh/requirement.md), [HLD](../specs/screener-refresh-hld.md)).

## Decision

- A one-row table, `securities_data.screener_data_generation`, holds a counter.
- Each yield recompute invocation that committed at least one bond adds one, once, after its commits, also when it then fails.
- `ScreenerCopyHolder` reads the counter at most once per 30 seconds per environment, on requests and warm-ups, and reloads when it differs from the value remembered for its copy. The 60 and 55 minute lifetimes stay.
- A failed read, or a failed reload made only because the counter changed, serves the held copy; such a warm-up succeeds with `refreshed: false`. A copy past its lifetime is a required load whatever the counter says.
- The NSDL and bhavcopy publications and the reprocess command do not advance the counter.

## Consequences

- LLD sections 17.1, 17.3, 20.6, 20.9, 20.10, 20.11, 22.1, 23.5, 24.1, 24.8, 24.9 and 24.11; test cases U-SCR-43, U-SCR-44, U-YLD-40, I-SCR-23, I-YLD-16 and I-DB-11.
- One additive migration with a grant to `processing_reader` (read) and `processing_yield_recompute` (read and advance). No IAM, API, contract or web change.
- The database gets at most 120 one-row reads an hour per environment, and one extra load per environment per recompute invocation.
- A function killed before it advances the counter leaves the copies to their lifetime, until the run is resumed.
