# Deploy the Spring Boot API on Render

This deployment runs only `apps/api`. The repository's `apps/web` test UI is excluded
from the Docker build context and is not deployed to Render.

## Recommended: deploy the Blueprint

In Render, choose **New > Blueprint**, connect this repository and select the root
`render.yaml`. The Blueprint expects the existing `site-probe` PostgreSQL database
in the same workspace and creates:

- the `siteprobe-api` Docker web service in Frankfurt;
- the database connection and artifact signing secret;
- the `/actuator/health` health check.

Render asks for `SITEPROBE_CORS_ALLOWED_ORIGINS`. Enter the exact Vercel production
origin, without a trailing slash, for example:

    https://siteprobe.vercel.app

Multiple exact origins can be comma-separated:

    https://siteprobe.vercel.app,https://app.example.com

The committed Blueprint uses a free web-service plan for an initial deployment.
Change the plan in the Render dashboard before using the service for production
traffic. The existing free database must also be upgraded before its expiration date.

## Manual Web Service configuration

If the service is created from **New Web Service**, use these values:

| Render field | Value |
| --- | --- |
| Name | `siteprobe-api` |
| Language | `Docker` |
| Branch | `main` |
| Region | `Frankfurt (EU Central)`; use the same region for PostgreSQL |
| Root Directory | leave empty |
| Dockerfile Path | `./Dockerfile` |
| Docker Build Context Directory | `.` |
| Health Check Path | `/actuator/health` |

Docker services do not need a Build Command or Start Command. The image builds the
Spring Boot executable JAR with Java 21 and starts it using the Dockerfile entrypoint.
Render supplies `PORT`; the API listens on it at `0.0.0.0`.

Create a Render PostgreSQL database in the same region, then add these environment
variables to the web service:

| Environment variable | Value |
| --- | --- |
| `DATABASE_URL` | the database's **Internal Database URL** |
| `SITEPROBE_CORS_ALLOWED_ORIGINS` | the exact Vercel origin, without a trailing slash |
| `SITEPROBE_ARTIFACT_SIGNING_SECRET` | a random secret of at least 32 characters |
| `MANAGEMENT_HEALTH_REDIS_ENABLED` | `false` |

`DATABASE_URL` can use Render's native `postgresql://user:password@host/database`
format; the API converts it to the JDBC properties Spring Boot requires. You may
instead set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and
`SPRING_DATASOURCE_PASSWORD` explicitly. In that case the URL must start with
`jdbc:postgresql://`.

Do not enable the `local` Spring profile on Render. That profile points to localhost
development services. Redis is currently reserved for future coordination and is
not required for this deployment.

Render automatically exposes the service hostname to the application. Consequently,
API `Location` headers use `https://<service>.onrender.com`. Set
`SITEPROBE_PUBLIC_BASE_URL` only if the API uses a custom domain.

## Artifact persistence

PostgreSQL stores scans, findings and crawl state. Large response artifacts use the
local path `/var/lib/siteprobe/artifacts` inside the container.

Without a persistent disk those large artifacts are ephemeral and can disappear on
a restart or redeploy; scans and findings in PostgreSQL remain. For durable artifacts,
attach a Render persistent disk mounted at `/var/lib/siteprobe` (or replace the local
artifact-store implementation with object storage). A service with an attached disk
cannot scale to multiple instances.

## Verify after deployment

Replace the hostname and run:

    curl -fsS https://siteprobe-api.onrender.com/actuator/health

    curl -i -X POST https://siteprobe-api.onrender.com/api/v1/scans \
      -H 'Origin: https://siteprobe.vercel.app' \
      -H 'Content-Type: application/json' \
      -d '{"url":"https://example.com","profile":"QUICK"}'

The health response should report `UP`; the scan request should return `202 Accepted`
and an `Access-Control-Allow-Origin` header matching the configured Vercel origin.
