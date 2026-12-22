# Documentation map

| Document | Role | Authority |
|---|---|---|
| [specs/structured-file-processing-lld.md](specs/structured-file-processing-lld.md) | Low-level design | Authoritative for behaviour. Its sections agree; a contradiction between them is a defect to fix |
| [../contracts/](../contracts) | Four YAML processing contracts | Authoritative for field paths, rules, and mappings; override the YAML snippets in LLD section 6 |
| [specs/data-processing-service-openapi.yaml](specs/data-processing-service-openapi.yaml) (and `.json`) | Submission API, shared with data-fetch-service | Authoritative for `POST /v1/event-ingestions` |
| [specs/data-processing-service-read-openapi.yaml](specs/data-processing-service-read-openapi.yaml) (and `.json`) | Public read API | Authoritative for the six `GET` endpoints and, since 1.1.0, the two screener endpoints (decision 0011) |
| [specs/bond-screener-webapp-hld.md](specs/bond-screener-webapp-hld.md) | High-level design of the bond screener across this repository and bond-screener-web | Authoritative for the cross-repository design of that feature; the LLD is authoritative for this service's behaviour |
| [specs/screener-derived-values-hld.md](specs/screener-derived-values-hld.md) | High-level design of the screener's derived values (decision 0016) across this repository and bond-screener-web | Authoritative for the cross-repository design of that feature; the LLD is authoritative for this service's behaviour |
| [specs/bond-yield-hld.md](specs/bond-yield-hld.md) | High-level design of the bond yield (decisions 0020 and 0021) across this repository and bond-screener-web | Authoritative for the cross-repository design of that feature; the LLD is authoritative for this service's behaviour |
| [specs/bond-page-data-hld.md](specs/bond-page-data-hld.md) | High-level design of the bond page data (decisions 0022 to 0026) across this repository and bond-screener-web | Authoritative for the cross-repository design of that feature; the LLD is authoritative for this service's behaviour |
| [specs/structured-file-processing-spec.md](specs/structured-file-processing-spec.md) | Original functional specification | Historical; the LLD supersedes it where they differ |
| [plans/completed/data-processing-service-implementation-plan.md](plans/completed/data-processing-service-implementation-plan.md) | Original build plan: 48 PRs in nine stacks, all merged | Historical |
| [plans/active/](plans/active/README.md) | Plans for changes that span several PRs | Authoritative for the order and scope of that change while it is in progress |
| [plans/completed/bond-screener-webapp.md](plans/completed/bond-screener-webapp.md) and [its requirement](plans/completed/bond-screener-webapp/requirement.md) | Completed plan (2026-12-06) and approved requirement of the bond screener | Plan: historical record of the tasks, gates and PRs, and the user actions still open; requirement: authoritative for scope |
| [plans/completed/screener-derived-values.md](plans/completed/screener-derived-values.md) and [its requirement](plans/completed/screener-derived-values/requirement.md) | Completed plan (2026-12-19) and approved requirement (G1, 2026-12-18) of the screener's derived values | Historical record of that change; the requirement stays authoritative for its scope |
| [plans/completed/bond-yield.md](plans/completed/bond-yield.md) and [its requirement](plans/completed/bond-yield/requirement.md) | Completed plan (2026-12-22) and approved requirement (G1, 2026-12-20) of the bond yield | Historical record of that change; the requirement stays authoritative for its scope |
| [plans/active/bond-page-data.md](plans/active/bond-page-data.md) and [its requirement](plans/active/bond-page-data/requirement.md) | Active plan and approved requirement (G1, 2026-12-20) of the bond page data | Plan: authoritative for the order and scope of that change; requirement: authoritative for scope |
| [plans/tech-debt.md](plans/tech-debt.md) | Known gaps no current PR fixes | Factual record |
| [plans/implementation-context-spec.md](plans/implementation-context-spec.md) | Toolchain pins and deployment inputs | Authoritative for versions and pending inputs |
| [plans/implementation-status.md](plans/implementation-status.md) | What is actually built and verified | Factual record |
| [engineering/context-management.md](engineering/context-management.md) | When agents compact or clear their context, and what to keep | Authoritative for agent sessions |
| [engineering/java-standards.md](engineering/java-standards.md) | Code structure, naming, readability | Authoritative for code style |
| [engineering/testing-strategy.md](engineering/testing-strategy.md) | Test sizes and the required test-case catalogue | Authoritative for what must be tested |
| [engineering/pr-review.md](engineering/pr-review.md) | Review sequence and checklist | Authoritative for review |
| [decisions/](decisions/README.md) | Decision records made after 2026-10-02 | Each record also updates the LLD |

External references, owned by [data-fetch-service](https://github.com/maverickuser/data-fetch-service): its LLD (`docs/specs/data-puller-service-lld.md`) defines the manifest it produces and the event it consumes.

The YAML and JSON forms of each OpenAPI document must stay equivalent; `make check-contracts` verifies this. The JSON form is generated from the YAML (`JSON.pretty_generate` of the parsed YAML, with a final newline). The same check fails on a schema keyword that JSON Schema 2020-12 and OpenAPI 3.1 do not define, and on a null value anywhere except a schema's `const`, `default` or `example`, an item of its `enum` or `examples` (both must be lists), an example payload (an `example`, or an Example Object's `value`; its `summary` and `description` are checked), or an `x-` extension: in a YAML flow mapping such as `{ description: a, b }` a plain scalar ends at the comma and `b` becomes a stray null key, so quote any flow scalar holding `,`, `[`, `]`, `{`, `}` or ` #`.
