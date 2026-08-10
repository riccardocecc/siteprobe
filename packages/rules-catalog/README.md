# Rules catalog

Versioned descriptors live under `rules/`, are validated with the shared contract
suite and are packaged into the API at build time. Startup fails on duplicate IDs,
unknown dependencies, dependency cycles, or missing/orphaned implementations.

The completed WP3 catalog contains 27 static HTTP, redirect, security, performance,
accessibility and technical SEO rules. Descriptor metadata is the source of truth
for classification, severity, impact, effort, user/developer copy, references and
fix-template dependencies.

Rule identifiers and descriptors live outside engine code. Each rule will carry:

- a stable rule ID and semantic version;
- machine-readable prerequisites and dependencies;
- Simple and Developer messages;
- evidence requirements;
- deterministic tests and at least one generic remediation.

The 318-rule baseline will be imported incrementally after observation schemas stabilize.
