# Worker contract

Redis Streams messages use versioned JSON envelopes:

- scan-task.schema.json for commands delivered at least once;
- scan-result.schema.json for idempotently consumed results.

Every producer supplies a stable idempotency key, task deadline and trace context.
Worker errors must be user-safe and must never contain raw cookies, tokens or secrets.
