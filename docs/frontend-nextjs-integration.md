# SiteProbe backend integration for the Next.js frontend

This document is the complete handoff for integrating the Vercel-hosted Next.js
frontend with the SiteProbe Spring Boot API hosted on Render.

## 1. Production topology

| Component | Value |
| --- | --- |
| Frontend | Next.js on Vercel |
| Backend base URL | `https://siteprobe-api.onrender.com` |
| API version | `v1` |
| API prefix | `/api/v1` |
| Health check | `GET /actuator/health` |
| Authentication | None at present |
| API style | Asynchronous job creation followed by polling |

The browser must never receive the PostgreSQL URL, database username/password, or
`SITEPROBE_ARTIFACT_SIGNING_SECRET`. Those values belong only to the Render web
service.

## 2. Required environment variables

### Vercel

Create this environment variable in **Project > Settings > Environment Variables**:

```env
NEXT_PUBLIC_SITEPROBE_API_URL=https://siteprobe-api.onrender.com
```

Enable it for Production and Preview, then redeploy. Use the same value in a local
`.env.local` when testing the frontend against Render:

```env
NEXT_PUBLIC_SITEPROBE_API_URL=https://siteprobe-api.onrender.com
```

If the backend is running locally instead:

```env
NEXT_PUBLIC_SITEPROBE_API_URL=http://localhost:8080
```

The value must not end with `/`.

### Render CORS

The Render backend must contain the exact frontend origins, with no path and no
trailing slash. Multiple origins are comma-separated:

```env
SITEPROBE_CORS_ALLOWED_ORIGINS=https://www.ceccarani.it,https://ceccarani.it,https://personal-portfolio-lbuf6tsva-typo-apps-projects.vercel.app
```

Only include origins that are actually in use. After changing this value, redeploy
the Render service.

Important CORS behavior:

- origins are exact matches; arbitrary Vercel preview URLs are not automatically
  allowed;
- allowed methods are `GET`, `POST`, `DELETE`, and `OPTIONS`;
- allowed request headers are `Content-Type`, `X-Cancel-Token`, and
  `X-Correlation-Id`;
- exposed response headers are `Location` and `X-Correlation-Id`;
- cookies and credentialed CORS requests are not enabled, so do not set
  `credentials: "include"`.

For a changing Vercel preview URL, either add that exact origin to Render or proxy
the request through a Next.js Route Handler. Production should use the stable
`www.ceccarani.it` origin.

## 3. Endpoints at a glance

| Method | Endpoint | Purpose | Success |
| --- | --- | --- | --- |
| `POST` | `/api/v1/scans` | Create a scan | `202 Accepted` |
| `GET` | `/api/v1/scans/{scanId}` | Read status, progress, and coverage | `200 OK` |
| `GET` | `/api/v1/scans/{scanId}/findings` | Read paginated findings | `200 OK` |
| `DELETE` | `/api/v1/scans/{scanId}` | Request cancellation | `202 Accepted` |

The API is asynchronous. A successful `POST` means that the scan was accepted, not
that analysis has finished.

## 4. Recommended frontend flow

1. Validate and normalize a public `http://` or `https://` URL.
2. Create the scan with `POST /api/v1/scans`.
3. Keep `scanId` and `cancelToken` in component state.
4. Poll `GET /api/v1/scans/{scanId}` every 1.5-2.5 seconds.
5. Stop polling on `COMPLETED`, `PARTIAL`, `FAILED`, or `CANCELLED`.
6. For `COMPLETED` or `PARTIAL`, load findings.
7. If the user cancels, send `DELETE` with `X-Cancel-Token`, then continue polling
   until the backend reports `CANCELLED`.

Do not retry `POST /api/v1/scans` automatically after an ambiguous network failure:
the operation is not idempotent and an automatic retry can create duplicate scans.
Polling `GET` requests can safely be retried.

Render free instances can have a cold start. The UI should show a clear “waking up
the analysis service” state and should not apply an aggressive timeout to the first
request.

## 5. Create a scan

```http
POST /api/v1/scans
Content-Type: application/json
```

Minimal recommended request:

```json
{
  "url": "https://example.com",
  "profile": "STANDARD"
}
```

`url` must be an absolute URI and is limited to 4096 characters. The frontend
should prepend `https://` when a user enters only a hostname, then verify that the
result uses `http:` or `https:`.

### Scan profiles

| Profile | Pages | Depth | Browser budget | Lighthouse budget | Use |
| --- | ---: | ---: | ---: | ---: | --- |
| `QUICK` | 1 | 0 | 0 | 0 | Fast check of the submitted page |
| `STANDARD` | 25 | 3 | 5 | 2 | Recommended frontend default |
| `FULL` | 100 | 5 | 10 | 5 | Deep scan; slower and more expensive |
| `CUSTOM` | 25 by default | 3 by default | 5 by default | 2 by default | Explicit options |

All scans currently have a hard deadline of 20 minutes. The actual accepted limits
are returned in `effectiveLimits`; render those values instead of assuming that a
requested custom value was accepted.

### Optional custom options

```json
{
  "url": "https://example.com",
  "profile": "CUSTOM",
  "options": {
    "maxPages": 10,
    "maxDepth": 2,
    "respectRobots": true,
    "includeSubdomains": false,
    "browserPageBudget": 3,
    "lighthousePageBudget": 1,
    "locale": "en-US",
    "viewport": "MOBILE"
  }
}
```

Option constraints:

- `maxPages`: integer, minimum 1, hard maximum 100;
- `maxDepth`: integer, minimum 0, hard maximum 5;
- `browserPageBudget`: integer from 0 to 10;
- `lighthousePageBudget`: integer from 0 to 5;
- `locale`: language tag such as `en-US` or `it-IT`;
- `viewport`: `MOBILE` or `DESKTOP`;
- `respectRobots` defaults to `true`;
- `includeSubdomains` defaults to `false`.

Unknown JSON properties are rejected by the backend.

### Create response

Status: `202 Accepted`

```json
{
  "scanId": "67c5481b-a2f2-4206-a4ca-08da9e661f24",
  "status": "QUEUED",
  "statusUrl": "https://siteprobe-api.onrender.com/api/v1/scans/67c5481b-a2f2-4206-a4ca-08da9e661f24",
  "reportUrl": "https://siteprobe-api.onrender.com/api/v1/scans/67c5481b-a2f2-4206-a4ca-08da9e661f24/report",
  "cancelToken": "a-url-safe-random-token-at-least-32-characters",
  "effectiveLimits": {
    "maxPages": 25,
    "maxDepth": 3,
    "browserPageBudget": 5,
    "lighthousePageBudget": 2,
    "deadlineSeconds": 1200
  }
}
```

The response also has a `Location` header containing the status resource.

### Current `reportUrl` limitation

`reportUrl` is reserved for a future aggregate report endpoint. There is currently
no `GET /api/v1/scans/{scanId}/report` controller. Do not navigate to or fetch that
URL. Build the results page from `ScanStatusResponse` plus
`GET /api/v1/scans/{scanId}/findings`.

## 6. Poll scan status

```http
GET /api/v1/scans/{scanId}
```

Example response:

```json
{
  "scanId": "67c5481b-a2f2-4206-a4ca-08da9e661f24",
  "status": "CRAWLING",
  "target": {
    "requestedUrl": "https://example.com",
    "normalizedUrl": "https://example.com/",
    "finalUrl": "https://example.com/"
  },
  "profile": "STANDARD",
  "progress": {
    "stage": "CRAWLING",
    "completedTasks": 4,
    "plannedTasks": 12,
    "message": "Crawling discovered pages"
  },
  "coverage": {
    "discoveredUrls": 18,
    "crawledPages": 4,
    "browserPages": 0,
    "lighthousePages": 0,
    "skippedByRobots": 1,
    "failedPages": 0
  },
  "reportUrl": null,
  "createdAt": "2026-08-10T13:27:15.123Z",
  "completedAt": null
}
```

Nullable fields while a scan is running:

- `target.normalizedUrl`;
- `target.finalUrl`;
- `progress.message`;
- `reportUrl`;
- `completedAt`.

The current status implementation reports `browserPages` and `lighthousePages` as
zero. The UI must not infer that their configured budgets were fully executed.

### Status values and suggested UI labels

| Status | Terminal | Suggested label |
| --- | --- | --- |
| `QUEUED` | No | Waiting for the analysis worker |
| `VALIDATING` | No | Validating the target |
| `DISCOVERING` | No | Discovering pages and site metadata |
| `CRAWLING` | No | Crawling pages |
| `BROWSER_ANALYSIS` | No | Running browser checks |
| `LIGHTHOUSE` | No | Running Lighthouse checks |
| `CONSOLIDATING` | No | Consolidating evidence |
| `COMPLETED` | Yes | Analysis complete |
| `PARTIAL` | Yes | Complete with partial coverage |
| `FAILED` | Yes | Analysis failed |
| `CANCELLED` | Yes | Analysis cancelled |

`PARTIAL` is a usable result. Load and display its findings, but also show the
coverage counters and a partial-results notice.

For `FAILED`, the HTTP request still succeeds with `200`; the failure is represented
by `status: "FAILED"`. Show `progress.message` when available.

For a progress bar, use `completedTasks / plannedTasks` only when `plannedTasks > 0`.
Do not calculate percentages from the requested maximum page count.

## 7. Read findings

```http
GET /api/v1/scans/{scanId}/findings?limit=50&offset=0
```

Recommended timing: fetch findings only after `COMPLETED` or `PARTIAL`.

### Filters

All filters are optional and enum values are case-sensitive.

```text
category=SECURITY
classification=ERROR
severity=HIGH
limit=50
offset=0
```

The filters can be combined:

```http
GET /api/v1/scans/{scanId}/findings?category=TECHNICAL_SEO&severity=HIGH&limit=50&offset=0
```

Pagination limits:

- `limit`: 1-200, default 50;
- `offset`: 0 or greater, default 0;
- request the next page while `offset + items.length < total`.

### Finding enums

Categories:

```text
SECURITY
PERFORMANCE
ACCESSIBILITY
TECHNICAL_SEO
INFRASTRUCTURE
PRIVACY
CRAWL
CONSISTENCY
```

Classifications:

```text
ERROR
WARNING
OPPORTUNITY
PASSED
MANUAL_REVIEW
NOT_APPLICABLE
EXECUTION_ERROR
```

Severities:

```text
CRITICAL
HIGH
MEDIUM
LOW
INFO
```

Confidence, impact, and effort levels:

```text
HIGH
MEDIUM
LOW
```

Finding lifecycle status:

```text
ACTIVE
RESOLVED
IGNORED
```

### Findings response

```json
{
  "scanId": "67c5481b-a2f2-4206-a4ca-08da9e661f24",
  "total": 1,
  "limit": 50,
  "offset": 0,
  "items": [
    {
      "findingId": "f10b44b8-e742-4aae-b78e-901df8ce9804",
      "pageId": "6b33f67f-d9df-4c48-aa45-9545d761f87e",
      "ruleId": "security.headers.hsts",
      "ruleVersion": "1.0.0",
      "rulesetVersion": "1.0.0",
      "category": "SECURITY",
      "classification": "WARNING",
      "severity": "HIGH",
      "confidence": "HIGH",
      "impact": "HIGH",
      "effort": "LOW",
      "status": "ACTIVE",
      "titleSimple": "Strict transport security is missing",
      "descriptionSimple": "The response does not advertise an HSTS policy.",
      "titleDeveloper": "Missing Strict-Transport-Security header",
      "descriptionDeveloper": "No Strict-Transport-Security response header was observed.",
      "recommendation": "Add an appropriate Strict-Transport-Security response header after verifying HTTPS coverage.",
      "affectedUrls": [
        "https://example.com/"
      ],
      "firstObservedAt": "2026-08-10T13:27:20.123Z",
      "sourceEngines": [
        "STATIC_HTTP"
      ],
      "references": [
        "https://developer.mozilla.org/docs/Web/HTTP/Headers/Strict-Transport-Security"
      ],
      "fixTemplates": [],
      "evidence": [
        {
          "type": "HTTP_HEADER",
          "observationId": "47ebefb9-6970-421a-8971-596f60d119cf",
          "sourceUrl": "https://example.com/",
          "selector": null,
          "excerpt": null,
          "redacted": false,
          "data": {
            "header": "Strict-Transport-Security",
            "present": false
          }
        }
      ]
    }
  ]
}
```

`pageId` can be `null`. In evidence, `selector` and `excerpt` can be `null`; `data`
is an open JSON object and must be rendered defensively. Do not inject `excerpt` or
other returned strings as HTML.

Suggested default result order in the UI:

1. classification different from `PASSED` and `NOT_APPLICABLE`;
2. severity `CRITICAL`, `HIGH`, `MEDIUM`, `LOW`, `INFO`;
3. category and title.

Do not invent a numeric “site score”: the backend does not currently return one.

## 8. Cancel a scan

Use the token returned by the create response:

```http
DELETE /api/v1/scans/{scanId}
X-Cancel-Token: {cancelToken}
```

Success is `202 Accepted` with an empty response body. Cancellation is cooperative,
so keep polling until status becomes `CANCELLED`.

The cancellation token:

- is unrelated to the PostgreSQL password and artifact-signing secret;
- authorizes cancellation of only that scan;
- should be kept in memory, or in `sessionStorage` if recovery across a refresh is
  required;
- should not be written to analytics, logs, query strings, or localStorage;
- is returned only once, in the create response.

A wrong token is deliberately returned as `404 SCAN_NOT_FOUND`. Cancelling an
already terminal scan returns `409 SCAN_ALREADY_TERMINAL`.

## 9. Error contract

API errors use `Content-Type: application/problem+json` and include an
`X-Correlation-Id` response header.

```json
{
  "type": "https://siteprobe.dev/problems/validation-failed",
  "title": "Request validation failed",
  "status": 400,
  "code": "VALIDATION_FAILED",
  "detail": "One or more request parameters are invalid.",
  "instance": "/api/v1/scans",
  "correlationId": "57c62fe7-c606-4d90-b80c-788ff6b6bd29",
  "invalidParams": [
    {
      "name": "url",
      "reason": "must not be blank"
    }
  ]
}
```

Known error codes:

| HTTP | Code | Meaning |
| ---: | --- | --- |
| 400 | `VALIDATION_FAILED` | Bean validation failed |
| 400 | `MALFORMED_JSON` | JSON could not be parsed, including unknown properties or bad enums |
| 400 | `TARGET_URL_REQUIRED` | URL is empty |
| 400 | `TARGET_URL_TOO_LONG` | URL exceeds 4096 characters |
| 400 | `TARGET_URL_INVALID` | URL is not an absolute URI |
| 400 | `SCAN_LIMIT_EXCEEDED` | Custom values exceed backend hard limits |
| 400 | `INVALID_REQUEST` | Invalid path, query, or missing header parameter |
| 404 | `SCAN_NOT_FOUND` | Scan is absent or cancellation token is invalid |
| 409 | `SCAN_ALREADY_TERMINAL` | Cancellation was requested after completion |
| 500 | `INTERNAL_ERROR` | Unexpected backend error |

The OpenAPI contract also reserves `429` for scan creation. Handle it generically as
a temporary capacity/rate-limit condition even though the current implementation
does not yet expose a dedicated rate limiter.

Display the safe `detail` message to the user. Keep `code` and `correlationId` in the
error state so they can be copied into a support report.

There is a distinction between:

- HTTP/API failure: non-2xx response with `ProblemDetails`;
- scan execution failure: `GET` succeeds with `status: "FAILED"`.

## 10. Copy-ready TypeScript API client

Create a module such as `lib/siteprobe.ts`:

```ts
export type ScanProfile = "QUICK" | "STANDARD" | "FULL" | "CUSTOM";

export type ScanStatus =
  | "QUEUED"
  | "VALIDATING"
  | "DISCOVERING"
  | "CRAWLING"
  | "BROWSER_ANALYSIS"
  | "LIGHTHOUSE"
  | "CONSOLIDATING"
  | "COMPLETED"
  | "PARTIAL"
  | "FAILED"
  | "CANCELLED";

export type FindingCategory =
  | "SECURITY"
  | "PERFORMANCE"
  | "ACCESSIBILITY"
  | "TECHNICAL_SEO"
  | "INFRASTRUCTURE"
  | "PRIVACY"
  | "CRAWL"
  | "CONSISTENCY";

export type FindingClassification =
  | "ERROR"
  | "WARNING"
  | "OPPORTUNITY"
  | "PASSED"
  | "MANUAL_REVIEW"
  | "NOT_APPLICABLE"
  | "EXECUTION_ERROR";

export type FindingSeverity = "CRITICAL" | "HIGH" | "MEDIUM" | "LOW" | "INFO";
export type FindingLevel = "HIGH" | "MEDIUM" | "LOW";
export type FindingStatus = "ACTIVE" | "RESOLVED" | "IGNORED";
export type Viewport = "MOBILE" | "DESKTOP";

export interface ScanOptions {
  maxPages?: number;
  maxDepth?: number;
  respectRobots?: boolean;
  includeSubdomains?: boolean;
  browserPageBudget?: number;
  lighthousePageBudget?: number;
  locale?: string;
  viewport?: Viewport;
}

export interface CreateScanRequest {
  url: string;
  profile: ScanProfile;
  options?: ScanOptions;
}

export interface EffectiveLimits {
  maxPages: number;
  maxDepth: number;
  browserPageBudget: number;
  lighthousePageBudget: number;
  deadlineSeconds: number;
}

export interface CreateScanResponse {
  scanId: string;
  status: "QUEUED";
  statusUrl: string;
  reportUrl: string;
  cancelToken: string;
  effectiveLimits: EffectiveLimits;
}

export interface ScanStatusResponse {
  scanId: string;
  status: ScanStatus;
  target: {
    requestedUrl: string;
    normalizedUrl: string | null;
    finalUrl: string | null;
  };
  profile: ScanProfile;
  progress: {
    stage: ScanStatus;
    completedTasks: number;
    plannedTasks: number;
    message: string | null;
  };
  coverage: {
    discoveredUrls: number;
    crawledPages: number;
    browserPages: number;
    lighthousePages: number;
    skippedByRobots: number;
    failedPages: number;
  };
  reportUrl: string | null;
  createdAt: string;
  completedAt: string | null;
}

export interface FindingEvidence {
  type:
    | "HTTP_EXCHANGE"
    | "HTTP_HEADER"
    | "DOM_NODE"
    | "CRAWL_GRAPH"
    | "ROBOTS"
    | "SITEMAP";
  observationId: string;
  sourceUrl: string;
  selector: string | null;
  excerpt: string | null;
  redacted: boolean;
  data: Record<string, unknown>;
}

export interface Finding {
  findingId: string;
  pageId: string | null;
  ruleId: string;
  ruleVersion: string;
  rulesetVersion: string;
  category: FindingCategory;
  classification: FindingClassification;
  severity: FindingSeverity;
  confidence: FindingLevel;
  impact: FindingLevel;
  effort: FindingLevel;
  status: FindingStatus;
  titleSimple: string;
  descriptionSimple: string;
  titleDeveloper: string;
  descriptionDeveloper: string;
  recommendation: string;
  affectedUrls: string[];
  firstObservedAt: string;
  sourceEngines: string[];
  references: string[];
  fixTemplates: string[];
  evidence: FindingEvidence[];
}

export interface FindingListResponse {
  scanId: string;
  total: number;
  limit: number;
  offset: number;
  items: Finding[];
}

export interface ProblemDetails {
  type: string;
  title: string;
  status: number;
  code: string;
  detail?: string;
  instance?: string;
  correlationId: string;
  invalidParams?: Array<{ name: string; reason: string }>;
}

export class SiteProbeApiError extends Error {
  constructor(public readonly problem: ProblemDetails) {
    super(problem.detail ?? problem.title);
    this.name = "SiteProbeApiError";
  }
}

const configuredBaseUrl = process.env.NEXT_PUBLIC_SITEPROBE_API_URL;

if (!configuredBaseUrl) {
  throw new Error("NEXT_PUBLIC_SITEPROBE_API_URL is not configured");
}

export const SITEPROBE_API_URL = configuredBaseUrl.replace(/\/$/, "");

async function apiFetch<T>(path: string, init?: RequestInit): Promise<T> {
  const headers = new Headers(init?.headers);
  headers.set("Accept", "application/json, application/problem+json");

  const response = await fetch(`${SITEPROBE_API_URL}${path}`, {
    ...init,
    headers,
  });

  const responseText = await response.text();

  if (!response.ok) {
    const fallback: ProblemDetails = {
      type: "about:blank",
      title: `HTTP ${response.status}`,
      status: response.status,
      code: "HTTP_ERROR",
      detail: "The analysis service could not complete the request.",
      correlationId: response.headers.get("X-Correlation-Id") ?? "unknown",
    };

    let problem = fallback;
    if (responseText) {
      try {
        problem = JSON.parse(responseText) as ProblemDetails;
      } catch {
        // Retain the safe fallback for a non-JSON proxy/platform error.
      }
    }
    throw new SiteProbeApiError(problem);
  }

  if (!responseText) {
    return undefined as T;
  }

  return JSON.parse(responseText) as T;
}

export function createScan(request: CreateScanRequest, signal?: AbortSignal) {
  return apiFetch<CreateScanResponse>("/api/v1/scans", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(request),
    signal,
  });
}

export function getScan(scanId: string, signal?: AbortSignal) {
  return apiFetch<ScanStatusResponse>(`/api/v1/scans/${encodeURIComponent(scanId)}`, {
    cache: "no-store",
    signal,
  });
}

export interface FindingFilters {
  category?: FindingCategory;
  classification?: FindingClassification;
  severity?: FindingSeverity;
  limit?: number;
  offset?: number;
}

export function getFindings(
  scanId: string,
  filters: FindingFilters = {},
  signal?: AbortSignal,
) {
  const query = new URLSearchParams();

  if (filters.category) query.set("category", filters.category);
  if (filters.classification) query.set("classification", filters.classification);
  if (filters.severity) query.set("severity", filters.severity);
  query.set("limit", String(filters.limit ?? 50));
  query.set("offset", String(filters.offset ?? 0));

  return apiFetch<FindingListResponse>(
    `/api/v1/scans/${encodeURIComponent(scanId)}/findings?${query.toString()}`,
    { cache: "no-store", signal },
  );
}

export async function cancelScan(
  scanId: string,
  cancelToken: string,
  signal?: AbortSignal,
) {
  await apiFetch<void>(`/api/v1/scans/${encodeURIComponent(scanId)}`, {
    method: "DELETE",
    headers: { "X-Cancel-Token": cancelToken },
    signal,
  });
}

export const TERMINAL_SCAN_STATUSES = new Set<ScanStatus>([
  "COMPLETED",
  "PARTIAL",
  "FAILED",
  "CANCELLED",
]);
```

## 11. Polling pattern for a client component

The scan page must be a client component because it owns form state and polling:

```tsx
"use client";

import { useEffect, useState } from "react";
import {
  createScan,
  getFindings,
  getScan,
  TERMINAL_SCAN_STATUSES,
  type CreateScanResponse,
  type FindingListResponse,
  type ScanStatusResponse,
} from "@/lib/siteprobe";

export function SiteAnalysisExample() {
  const [accepted, setAccepted] = useState<CreateScanResponse | null>(null);
  const [scan, setScan] = useState<ScanStatusResponse | null>(null);
  const [findings, setFindings] = useState<FindingListResponse | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function start(url: string) {
    setError(null);
    setScan(null);
    setFindings(null);
    const created = await createScan({ url, profile: "STANDARD" });
    setAccepted(created);
  }

  useEffect(() => {
    if (!accepted?.scanId) return;

    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    let stopped = false;

    async function poll() {
      try {
        const current = await getScan(accepted!.scanId, controller.signal);
        if (stopped) return;

        setScan(current);
        setError(null);

        if (TERMINAL_SCAN_STATUSES.has(current.status)) {
          if (current.status === "COMPLETED" || current.status === "PARTIAL") {
            setFindings(
              await getFindings(current.scanId, { limit: 200 }, controller.signal),
            );
          }
          return;
        }

        timer = setTimeout(poll, 2000);
      } catch (cause) {
        if (controller.signal.aborted || stopped) return;
        setError(cause instanceof Error ? cause.message : "Polling failed");
        timer = setTimeout(poll, 4000);
      }
    }

    void poll();

    return () => {
      stopped = true;
      controller.abort();
      if (timer) clearTimeout(timer);
    };
  }, [accepted?.scanId]);

  return null; // Replace with the project's UI.
}
```

In development, React Strict Mode can mount effects twice. The cleanup above prevents
two active polling loops. Scan creation must remain in an explicit form submit or
button handler, never in an effect.

## 12. UI behavior requirements

The analysis page should implement these states explicitly:

- idle: URL input and profile choice;
- submitting: disable the submit button and show service startup feedback;
- active: status label, backend message, progress, and coverage;
- partial: show findings plus a partial-coverage warning;
- completed: show findings and filters;
- failed: show the failure message and allow a new scan;
- cancelled: confirm cancellation and allow a new scan;
- API/network error: show safe detail and correlation ID;
- empty findings: valid empty state, not an error.

Accessibility requirements:

- the URL input needs a visible label;
- status changes should use `aria-live="polite"`;
- errors should use `role="alert"`;
- do not communicate severity using color alone;
- cancellation and resubmission buttons must have unambiguous labels;
- external reference links must use `rel="noreferrer"` when opened in a new tab.

## 13. Data and security boundaries

The frontend may know only:

- the public backend URL;
- scan IDs;
- the per-scan cancellation token;
- scan status and public findings.

The frontend must never contain:

- `DATABASE_URL`;
- the Render PostgreSQL hostname, username, or password;
- `SITEPROBE_ARTIFACT_SIGNING_SECRET`;
- Spring datasource credentials;
- any secret copied from the Render dashboard.

The target fetcher accepts public web targets on ports 80 and 443 and applies SSRF,
redirect, DNS-pinning, response-size, and timeout controls. The frontend should still
give immediate validation feedback for malformed URLs; backend rejection remains the
source of truth.

There is currently no end-user authentication. Do not treat scan IDs as private
authorization. Before opening the API to significant public traffic, add product-level
rate limiting/abuse controls or a Next.js server-side access layer.

## 14. Cache, persistence, and retention

- status and finding requests must use `cache: "no-store"`;
- scans and findings are persisted in PostgreSQL;
- reports are retained for 30 days by current backend configuration;
- large artifacts are retained for 14 days but use local Render storage unless a
  persistent disk is attached;
- a Render restart can remove local large artifacts, while PostgreSQL scan/finding
  records remain;
- do not use Next.js static generation for live scan data.

## 15. Verification commands

Backend health:

```bash
curl -fsS https://siteprobe-api.onrender.com/actuator/health
```

Expected essential response:

```json
{"status":"UP"}
```

CORS and scan creation from the Vercel origin:

```bash
curl -i -X POST https://siteprobe-api.onrender.com/api/v1/scans \
  -H 'Origin: https://www.ceccarani.it' \
  -H 'Content-Type: application/json' \
  -d '{"url":"https://example.com","profile":"QUICK"}'
```

Verify all of the following:

- HTTP status is `202`;
- `Access-Control-Allow-Origin` equals the supplied frontend origin;
- `Location` points to `/api/v1/scans/{scanId}`;
- response JSON contains `scanId` and `cancelToken`.

Then poll using the returned UUID:

```bash
curl -fsS https://siteprobe-api.onrender.com/api/v1/scans/{scanId}
```

Load findings after completion:

```bash
curl -fsS 'https://siteprobe-api.onrender.com/api/v1/scans/{scanId}/findings?limit=50&offset=0'
```

## 16. Troubleshooting

### Browser reports a CORS error

1. Read `window.location.origin` in the failing deployment.
2. Add that exact value to `SITEPROBE_CORS_ALLOWED_ORIGINS` on Render.
3. Do not include a trailing slash or pathname.
4. Redeploy Render.
5. Confirm the preflight uses only supported headers.

### Request goes to `undefined/api/v1/...`

`NEXT_PUBLIC_SITEPROBE_API_URL` was absent at build time. Add it in Vercel and
redeploy; changing an environment variable does not alter an already built client
bundle.

### First request is slow or fails temporarily

The free Render service may be waking up. Show a waiting state and let the user retry
manually. Do not automatically retry scan creation.

### Scan never appears complete

Inspect `status`, `progress.message`, and `coverage`. Stop only on the four documented
terminal statuses. The hard deadline is 20 minutes.

### Findings endpoint returns an empty array

This is valid. It can mean no persisted findings match the current filters. Reset
filters and compare `items.length` with `total`.

### `reportUrl` returns 404

This is expected in the current backend version. Use the findings endpoint.

## 17. Final integration checklist

- [ ] `NEXT_PUBLIC_SITEPROBE_API_URL` exists in Vercel Production and Preview.
- [ ] Render CORS contains the exact stable frontend origin.
- [ ] No database or backend secret exists in Vercel frontend variables.
- [ ] URL validation permits only absolute `http`/`https` targets.
- [ ] `STANDARD` is the default profile.
- [ ] Scan creation handles `202`, not only `200`.
- [ ] `scanId` and `cancelToken` are retained after creation.
- [ ] Polling uses `cache: "no-store"` and cleans up timers/requests.
- [ ] Polling stops on all four terminal statuses.
- [ ] `PARTIAL` loads findings and shows a coverage warning.
- [ ] `FAILED` is handled as a status response, not only an HTTP error.
- [ ] Finding pagination and exact enum filters are implemented.
- [ ] Cancellation sends `X-Cancel-Token` and continues polling.
- [ ] `ProblemDetails.detail`, `code`, and `correlationId` are retained.
- [ ] `reportUrl` is not used until its endpoint is implemented.
- [ ] The UI does not invent a numeric score.
- [ ] Cold-start, empty-result, CORS, and network-error states are present.
