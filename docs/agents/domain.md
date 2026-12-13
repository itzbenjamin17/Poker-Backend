# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`GLOSSARY.md`** at the repo root for the canonical ubiquitous language (avoided jargon terms live in [Naming And Javadoc](../../CODING_STANDARDS.md#naming-and-javadoc)).
- **`AGENTS.md`** and **`CODING_STANDARDS.md`** at the repo root for workflow rules and review standards.
- **`docs/ai/PROJECT.md`** as the canonical system architecture and runtime invariants context.
- **`CLAUDE.md`** and **`GEMINI.md`** at the repo root as compatibility entry points.
- **`docs/adr/`** — read ADRs that touch the area you're about to work in.

## File structure

Single-context repo:

```
/
├── AGENTS.md
├── CLAUDE.md
├── CODING_STANDARDS.md
├── GEMINI.md
├── GLOSSARY.md
├── docs/ai/PROJECT.md
├── docs/adr/
│   ├── 0001-encrypted-state-image-wal-with-spring-aop.md
│   ├── 0002-stateless-jwt-session-membership-validation.md
│   ├── 0003-authoritative-in-memory-domain-model-without-external-database.md
│   ├── 0004-unified-room-and-game-identity-lifecycle.md
│   ├── 0005-hierarchical-monitor-locking-order.md
│   ├── 0006-epoch-deadline-lifecycle-scheduling.md
│   ├── 0007-room-coordinator-single-boundary-concurrency.md
│   └── 0008-explicit-room-runtime-with-immutable-room-state.md
└── src/
```

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), use the term as defined in `GLOSSARY.md`. Avoid the banned jargon listed in [Naming And Javadoc](../../CODING_STANDARDS.md#naming-and-javadoc).

If the concept you need isn't in the glossary yet, that's a signal — either you're inventing language the project doesn't use (reconsider) or there's a real gap to capture via `/domain-modeling`.

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR-0003 (authoritative in-memory domain model without external database) — but worth reopening because…_
