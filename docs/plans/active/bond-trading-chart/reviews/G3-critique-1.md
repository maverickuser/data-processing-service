# G3 plan critique, round 1 (summary)
Verdict: changes needed. No blocking findings.
- C22 required: T8-T14 stall on the owner's alarm check in T6; separate it so it blocks only T14.
- C23 required: T12 does not own every test it breaks (I-WEB-16/17/20/21, U-WEB-25/26/35); T13 claims some wrongly.
- C24 required: status file, plan log, catalogue and AGENTS.md map updates belong in each PR, not the last one.
- C25-C29 suggestions: measure read latency in T4; keep the live chart's periods untouched in T11; split shared test IDs;
  keep the dialog's browser coverage; U-WEB-20 in T10 and active plan named in web AGENTS.md.
