# Implementation roadmap

The work packages are an implementation order, not separate product versions.

1. Foundation (completed): monorepo, contracts, PostgreSQL, Redis, artifact port and CI.
2. Secure fetch (completed): target policy, DNS/IP checks, pinned HTTP transport,
   manual redirects, HTTP/TLS observations, PostgreSQL/artifact persistence and
   asynchronous scan-task orchestration with retry, lease recovery, cancellation
   and public create/status/cancel REST endpoints.
3. Static rules (in progress): static HTML observation/persistence, six initial
   versioned rules, typed evidence and findings API are implemented. Remaining:
   broader catalog coverage, descriptor-driven loading and rule dependency planning.
4. Crawler: robots, sitemaps, bounded frontier, graph and trap prevention.
5. Browser worker: isolated Playwright, DOM, network, console, storage and screenshot.
6. Accessibility: axe adapter, manual review and deduplication.
7. Lighthouse: pinned runs, raw artifacts and normalized audits.
8. Consistency: stable fact index and cross-engine rules.
9. Scoring and Fix Pack: explainable score, stack detection and fix dependencies.
10. Report: Next.js UI, exports, sharing and compare.
11. Hardening: security corpus, load, chaos, retention and observability.
12. Release: golden corpus, documentation and acceptance.
