# SiteProbe crawl worker

Separable Java worker boundary for DNS, TLS, controlled HTTP fetches, HTML parsing,
robots, sitemaps and crawl graph construction.

The first implementation can run from the API deployment while preserving this
contractual boundary. Extraction into a separate process must not change worker
messages or observations.
