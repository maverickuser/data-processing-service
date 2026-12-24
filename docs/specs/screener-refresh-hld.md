# Screener refresh after a yield recompute — high-level design

Status: proposed · Requirement: [requirement.md](../plans/completed/screener-refresh/requirement.md) · Decision: [0033](../decisions/0033-reload-screener-copies-after-recompute.md)

## 1. Problem and goals

After the owner's manual yield recompute, the bond list serves its in-memory copy for up to 60 minutes, so it can show an older yield than the bond page. Goal: after a committed recompute, the list matches the page within about 90 seconds (AC-1 to AC-5).

## 2. Non-goals

No reload for NSDL or bhavcopy publications or the reprocess command; no check on every request; no forced warm-up; no API, web, contract or IAM change. A mismatch while a recompute runs is accepted.

## 3. Context

`ScreenerCopyHolder` keeps one copy per read environment and reloads it by age only (LLD section 20.9). `RecomputeStoredYields` commits bond by bond, across one or more invocations of `yield-recompute` (LLD section 24.8). The two run in different functions with different database roles, and share only the database.

## 4. Design

### 4.1 Components and responsibilities

All in data-processing-service.

| Component | Package | Responsibility | New or changed |
|---|---|---|---|
| `screener_data_generation` | migration | One row, one counter; two grants | New |
| `DataGenerationMarker`, `JdbcDataGenerationMarker` | `bondyield.application`, `bondyield.adapter.persistence` | Add one to the counter | New |
| `RecomputeStoredYields` | `bondyield.application` | Advance once per invocation that committed a bond | Changed |
| `DataGenerationSource`, `JdbcDataGenerationSource` | `screener.application`, `screener.adapter.persistence` | Read the counter, 2-second timeout | New |
| `ScreenerCopyHolder` | `screener.application` | Check at most every 30 seconds; reload on change | Changed |

### 4.2 Data flow

```mermaid
sequenceDiagram
  participant O as Owner's workflow
  participant R as yield-recompute
  participant DB as PostgreSQL
  participant A as read function
  participant B as Browser (CloudFront, 60 s)
  O->>R: invoke (one batch)
  loop each ISIN
    R->>DB: recompute and commit
  end
  opt at least one committed, also on a later failure
    R->>DB: generation + 1
  end
  B->>A: screener request or warm-up
  opt last read at least 30 s ago
    A->>DB: read generation
    alt read fails
      A-->>A: WARN, keep the copy
    else value changed
      A->>DB: load the copy
      alt load fails
        A-->>A: keep the copy, retry after the next read
      end
    end
  end
  A-->>B: response from the copy
```

### 4.3 Interfaces and contracts

No public API, event, file or Terraform output changes. The only shared interface is the table: the recompute writes it and the screener reads it.

### 4.4 Data and state

`securities_data.screener_data_generation (id BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (id), generation BIGINT NOT NULL CHECK (generation >= 0))`, seeded with one row of 0, kept for ever; script in LLD section 22.1. An advance that updates no row is a failed advance. Each environment holds in memory the last value read, the value remembered for its copy, and the time of the last read.

## 5. Alternatives considered

- **Advance inside each bond's transaction.** Closes the gap when a function dies before advancing, but every environment with traffic would reload every 30 seconds for the whole run. Rejected; resuming the run covers the gap.
- **Read the generation inside the load snapshot.** Exact, but it changes `ScreenerSource`, `ScreenerLoad` and the load statements. Reading before the load can only cause one extra reload.
- **Derive a marker from `security_yields.computed_at`.** Needs no table, but the bhavcopy and NSDL writes also move it, which the owner excluded, and it needs an index or a scan.
- **Push to the read function (invoke or force a warm-up).** Reaches only one environment and needs new IAM.
- **Shorter copy lifetime.** More loads all day for an event that happens a few times.

## 6. Non-functional design

**Observability.** `Screener copy loaded` gains `reason` (`absent`, `expired`, `dataChanged`); `Screener data generation read failed` (WARN, class only); `Screener data generation advanced` and `not advanced` (LLD 20.10, 24.9). No alarm (requirement). No new metric: the requirement asks for logs, `ScreenerCopyLoad` already counts the added loads with `reason` in the log, and `database-cpu-credits` watches their cost. A failed optional warm-up reload does not fail its invocation, so it raises no errors alarm.

**Reliability.** 2-second query timeout on the read; the pool's 10-second connection timeout bounds a database that is unreachable. A failed read or optional reload serves the held copy. The advance is retried by resuming the run (LLD 24.8).

**Performance and capacity.** At most one primary-key read per environment per 30 seconds, at most 10 environments. One extra load per environment per recompute invocation, about 2 s of database time each (LLD 20.9). No new resource or cost.

**Security and data.** `processing_reader` gets `SELECT`; `processing_yield_recompute` gets `SELECT` and `UPDATE (generation)`; no other grant, no insert or delete (LLD 23.5). The counter is not sensitive. No IAM change.

**Compatibility and rollout.** Additive migration with `lock_timeout` 10 s; the previous release ignores the table. No setting, no feature flag.

## 7. Test strategy

| Criterion | Unit | Integration |
|---|---|---|
| AC-1 change reloads after 30 s | U-SCR-43 | I-SCR-23 |
| AC-2 unchanged, no extra reload | U-SCR-43 | I-SCR-23 |
| AC-3 read failure serves the copy | U-SCR-44 | I-SCR-23 |
| AC-4 warm-up | U-SCR-43, U-SCR-44 | none: same holder path |
| AC-5 nothing committed, no advance | U-YLD-40 | I-YLD-16 |
| Migration and grants | none | I-DB-11, I-YLD-16 (`FunctionRolesIT`) |

No new load test: the load statements are unchanged.

## 8. Rollout and merge order

One repository, one implementation PR after the design. Every merge to `main` runs `deploy.yml`, a full production deploy: checks, persistent and application Terraform, the migration function, then alias promotion, so the table and grants exist before the new code serves. Do not merge or deploy while a recompute or reprocess runs. `ci.yml` and, for the implementation PR, `load.yml` run on the pull request; smoke tests run after the deploy. No recompute is needed for this change. Rollback reverts the code only and keeps the applied migration file (Flyway validates applied migrations; `AGENTS.md`: applied migrations are frozen), so a plain revert of the whole PR is not the rollback; the table stays unused.

## 9. Risks and open questions

| Risk | Mitigation |
|---|---|
| The function dies between commits and the advance | Resume the run (it recomputes the killed batch and advances); copies age out in 60 minutes anyway |
| A migration number collision with yield-near-maturity N-1 (both planned as V18) | Whichever merges first takes V18; the other renumbers and corrects its documents before merging |
| With the database unreachable, one request per 30 seconds waits up to about 10 seconds before serving its copy, and one that needs a load up to about 20 seconds before its `503` | Accepted: inside the 29-second limit; the screener latency runbook names the check (LLD 20.10) |
| A run of many invocations reloads each busy environment once per invocation | Bounded by the number of invocations; watched by `database-cpu-credits` |

Open questions: none.
