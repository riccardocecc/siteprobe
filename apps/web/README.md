# SiteProbe web

Single-page interface for starting scans and inspecting progress, coverage,
findings and redacted evidence from the SiteProbe API.

## Local development

Start the API on port 8080, then run:

    npm install
    npm run dev

The development server proxies `/api` and `/actuator` to
`SITEPROBE_API_BASE_URL`, defaulting to `http://127.0.0.1:8080`.

For a separately hosted frontend, set `NEXT_PUBLIC_SITEPROBE_API_BASE_URL` to a
public API origin that allows browser requests.
