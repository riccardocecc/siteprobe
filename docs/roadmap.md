# Implementation roadmap

The work packages are an implementation order, not separate product versions.

1. Foundation (completed): monorepo, contracts, PostgreSQL, Redis, artifact port and CI.
2. Secure fetch (completed): target policy, DNS/IP checks, pinned HTTP transport,
   manual redirects, HTTP/TLS observations, PostgreSQL/artifact persistence and
   asynchronous scan-task orchestration with retry, lease recovery, cancellation
   and public create/status/cancel REST endpoints.
3. Static rules (completed): descriptor-driven catalog and dependency planning,
   static HTML observation/persistence, 27 initial HTTP/security/performance/a11y/SEO
   rules, redacted multi-evidence and paginated findings API.
4. Crawler (completed): prioritized URL discovery from sitemap, HTTP `Link`,
   canonical and navigation sources; host/robots enforcement; bounded page, depth,
   request, byte and discovery budgets; query, path-template, calendar, pagination,
   duplicate-content and origin-circuit anti-trap controls; persisted frontier and
   link graph; independently leased/retried `CRAWL_PAGE` tasks; non-HTML guards;
   bounded XML/gzip sitemap-index traversal; external-link sampling; and a final
   `CONSISTENCY_SITE` task that emits 38 evidence-backed crawl/robots/sitemap and
   cross-page findings. Child failures retain useful results as `PARTIAL`.
5. Browser worker: isolated Playwright, DOM, network, console, storage and screenshot.
6. Accessibility: axe adapter, manual review and deduplication.
7. Lighthouse: pinned runs, raw artifacts and normalized audits.
8. Consistency: stable fact index and cross-engine rules.
9. Scoring and Fix Pack: explainable score, stack detection and fix dependencies.
10. Report: Next.js UI, exports, sharing and compare.
11. Hardening: security corpus, load, chaos, retention and observability.
12. Release: golden corpus, documentation and acceptance.
