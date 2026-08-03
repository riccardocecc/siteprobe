# ADR 0001: monorepo with process boundaries

Status: accepted

Date: 2026-08-03

## Context

SiteProbe combines a Spring Boot API/orchestrator, controlled Java crawl work, an
isolated Node browser worker, a Next.js UI, shared contracts and deterministic
fixtures. These components must evolve together while remaining independently
deployable where isolation or scaling requires it.

## Decision

Use one monorepo with applications under apps, shared machine-readable contracts
under packages, deployment resources under infra and test targets under fixtures.

The API and crawl worker may initially share a Java deployment. They communicate
through the same application ports and versioned worker envelopes that a separate
deployment would use. The browser worker is always a separate process/container.

PostgreSQL is the source of truth and the current durable task queue: workers claim
rows with leases, retry metadata and idempotency keys. Redis remains available for
future cross-process events and progress fan-out, but it is not required by the
current Java seed-fetch path. Large immutable artifacts are accessed through a
provider-neutral storage port.

## Consequences

- Contract changes and their consumers can be reviewed atomically.
- Browser isolation remains an architectural boundary from the first implementation.
- Application code cannot import external Lighthouse, axe or Playwright DTOs into
  the public API.
- CI validates shared contracts before compiling applications.
