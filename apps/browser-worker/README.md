# SiteProbe browser worker

Isolated Node.js worker boundary for Playwright, Chromium, axe-core and Lighthouse.

It will run in a pinned, sandboxed container with a restricted network policy. The
worker communicates only through versioned task/result messages and artifact storage.
