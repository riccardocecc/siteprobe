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
- metadata-only capture for non-HTML link targets, without DOM analysis;
- persisted crawl frontier, skip reasons and link graph;
- static analysis on every successfully crawled page;
- PARTIAL completion when a child page fails.

Sitemap discovery, richer trap detection and decomposition into durable per-page
tasks remain part of WP4. Sitemap directives found in robots are already persisted
for the next slice.
