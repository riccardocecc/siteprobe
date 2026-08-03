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

The current implementation milestone is WP1 Foundation.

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

Local-only service credentials are declared in infra/compose.yaml. Production secrets
must come from the deployment environment.

## Engineering constraints

- Target URL policy and redirect validation are implemented before any public fetch.
- Browser automation always runs outside the API process.
- Observations are raw immutable facts; findings are versioned rule conclusions.
- PostgreSQL is the source of truth and Redis Streams carries idempotent work.
- Large artifacts are immutable and accessed through the ArtifactStore port.
- Public reports redact secrets, tokens, cookies and sensitive URL values.
