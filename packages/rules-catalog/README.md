# Rules catalog

Versioned descriptors live under `rules/` and are validated with the shared
contract suite. The first WP3 slice covers final HTTP status/content type, CSP,
document language/title and primary-heading presence.

Rule identifiers and descriptors live outside engine code. Each rule will carry:

- a stable rule ID and semantic version;
- machine-readable prerequisites and dependencies;
- Simple and Developer messages;
- evidence requirements;
- deterministic tests and at least one generic remediation.

The 318-rule baseline will be imported incrementally after observation schemas stabilize.
