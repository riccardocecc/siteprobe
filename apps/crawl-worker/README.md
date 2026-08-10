# SiteProbe crawl worker

Separable Java worker boundary for DNS, TLS, controlled HTTP fetches, HTML parsing,
robots, sitemaps and crawl graph construction.

The first implementation can run from the API deployment while preserving this
contractual boundary. Extraction into a separate process must not change worker
messages or observations.

The current first crawler slice runs inside the durable seed task and provides:

- breadth-first internal-link discovery;
- conservative URL normalization with fragment removal for fetch identity;
- exact normalized-key and redirect-final alias deduplication, plus a
  three-query-variants-per-path guard;
- configurable page, depth and subdomain scope;
- per-origin robots fetching with SiteProbeBot/`*` selection, matched-rule
  evidence and fail-closed handling for unreachable policies;
- sitemap discovery from robots directives and `/sitemap.xml`, including XML
  sitemap indexes and gzip documents, before ordinary link candidates;
- finite sitemap limits: 20 files, nesting depth 2, 2,000 useful URLs, 5 MiB raw
  response and 10 MiB uncompressed body, all charged to crawl request/byte budgets;
- XML parsing with DTD, external entities and entity expansion disabled, plus
  persisted decisions for duplicate, invalid, out-of-scope and budgeted entries;
- metadata-only capture for non-HTML link targets, without DOM analysis;
- persisted crawl frontier, skip reasons and link graph;
- static analysis on every successfully crawled page;
- PARTIAL completion when a child page fails.

Richer trap detection, decomposition into durable per-page tasks and cross-page
rules remain part of WP4.
