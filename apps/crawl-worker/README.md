# SiteProbe crawl worker

Separable Java worker boundary for DNS, TLS, controlled HTTP fetches, HTML parsing,
robots, sitemaps and crawl graph construction.

The first implementation can run from the API deployment while preserving this
contractual boundary. Extraction into a separate process must not change worker
messages or observations.

The completed WP4 crawler runs through independently leased PostgreSQL tasks and
provides:

- breadth-first internal-link discovery;
- conservative URL normalization with fragment removal for fetch identity;
- exact normalized-key deduplication and fragment-independent fetch identities;
- configurable page, depth and subdomain scope, plus request, transferred-byte and
  discovery ceilings;
- prioritized frontier ordering for sitemap, canonical/HTTP `Link`, primary
  navigation and ordinary anchor candidates;
- query/key-set, path-template, calendar and pagination limiters, duplicate-content
  expansion control and an origin circuit breaker;
- per-origin robots fetching with SiteProbeBot/`*` selection, matched-rule
  evidence and fail-closed handling for unreachable policies;
- sitemap discovery from robots directives and `/sitemap.xml`, including XML
  sitemap indexes and gzip documents, before ordinary link candidates;
- finite sitemap limits: 20 files, nesting depth 2, 2,000 useful URLs, 5 MiB raw
  response and 10 MiB uncompressed body, all charged to crawl request/byte budgets;
- XML parsing with DTD, external entities and entity expansion disabled, plus
  persisted decisions for duplicate, invalid, out-of-scope and budgeted entries;
- metadata-only capture for non-HTML link targets, without DOM analysis;
- persisted crawl frontier, task ownership, skip reasons and resolved link graph;
- static analysis on every successfully crawled page;
- bounded sampling of external HTTP links;
- one idempotent, retryable `CRAWL_PAGE` task per scheduled URL;
- a final `CONSISTENCY_SITE` task with 38 descriptor-driven cross-page, crawl,
  canonical, duplicate, robots and sitemap findings;
- PARTIAL completion when a child page fails after its retry budget.
