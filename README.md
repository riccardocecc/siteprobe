# SiteProbe

Developer-first website technical analyzer that produces evidence-backed findings,
explainable scores and stack-specific fixes.

## Repository layout

    apps/
      api/              Spring Boot public API and orchestrator
      crawl-worker/     separable Java crawl worker boundary
      browser-worker/   isolated Node, Playwright, axe and Lighthouse worker
      web/              Next.js UI and BFF
    packages/
      api-contract/     OpenAPI public contract
      worker-contract/  versioned task and result JSON Schemas
      rules-catalog/    machine-readable rule metadata
      fix-templates/    versioned stack-specific remediation templates
    infra/              local and deployment infrastructure
    fixtures/test-sites deterministic integration and golden test inputs

WP1 Foundation, WP2 Secure Fetch, WP3 Static Rules and WP4 Crawler are implemented.
Every HTML page receives 27 descriptor-driven static findings; the final site
consolidation adds 38 crawl, link-graph, canonical, duplicate, robots and sitemap
findings with redacted evidence. Custom and standard scans use durable per-page
tasks, prioritized discovery, bounded XML/gzip sitemap traversal, persisted graph
state and anti-trap controls. A failed child page does not discard successful work.

## Prerequisites

- JDK 21
- Docker Desktop or another compatible Docker runtime
- Maven is provided by the wrapper

The build intentionally fails on a JDK other than 21. The repository includes a
.java-version file for compatible version managers.

## Verify

From the repository root:

    python3 tools/validate_contracts.py
    ./mvnw verify

The Java test suite uses Testcontainers and therefore needs Docker access.

## Run local infrastructure

    docker compose -f infra/compose.yaml up -d

Then start the API with the local profile:

    ./mvnw -pl apps/api spring-boot:run -Dspring-boot.run.profiles=local

Create and inspect a scan:

    curl -i -X POST http://localhost:8080/api/v1/scans \
      -H 'Content-Type: application/json' \
      -d '{"url":"https://example.com","profile":"QUICK"}'

    curl http://localhost:8080/api/v1/scans/{scanId}

    curl http://localhost:8080/api/v1/scans/{scanId}/findings

Findings can be filtered by `category`, `classification` and `severity`, for example:

    curl 'http://localhost:8080/api/v1/scans/{scanId}/findings?classification=ERROR'

The endpoint also supports `limit` (1-200) and `offset` pagination.

Cancel a non-terminal scan using the token returned only by the create response:

    curl -i -X DELETE http://localhost:8080/api/v1/scans/{scanId} \
      -H 'X-Cancel-Token: {cancelToken}'

Local-only service credentials are declared in infra/compose.yaml. Production secrets
must come from the deployment environment.

## Deploy the backend on Render

The root `Dockerfile` and `render.yaml` deploy only the Spring Boot API; `apps/web`
is excluded from the image. The Blueprint provisions the web service and PostgreSQL,
or the same service can be configured manually in the Render dashboard.

See [the Render deployment guide](docs/deployment/render.md) for the exact fields,
environment variables, Vercel CORS setting and artifact-persistence trade-off.

The complete Next.js handoff, including request/response schemas, polling,
cancellation, error handling and copy-ready TypeScript, is available in
[the frontend integration guide](docs/frontend-nextjs-integration.md).

## Engineering constraints

- Target URL policy and redirect validation are implemented before any public fetch.
- Browser automation always runs outside the API process.
- Observations are raw immutable facts; findings are versioned rule conclusions.
- PostgreSQL is the source of truth and claims durable tasks with `SKIP LOCKED`;
  Redis is reserved for progress notifications and ephemeral coordination.
- Large artifacts are immutable and accessed through the ArtifactStore port.
- Public reports redact secrets, tokens, cookies and sensitive URL values.
