# Worker contract

Cross-process worker messages use versioned JSON envelopes:

- scan-task.schema.json for commands delivered at least once;
- scan-result.schema.json for idempotently consumed results.

Every producer supplies a stable idempotency key, task deadline and trace context.
Worker errors must be user-safe and must never contain raw cookies, tokens or secrets.

The current seed-fetch worker uses PostgreSQL task rows directly. These envelopes
are reserved for independently deployed browser/crawl workers and remain transport
neutral; Redis Streams is one planned adapter, not the source of truth.
