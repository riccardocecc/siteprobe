# Secure HTTP fetcher

SecureHttpFetcher follows a redirect chain one hop at a time. Every hop passes through
TargetUrlPolicy and produces an immutable HttpExchangeObservation. A completed
HTTPS hop also produces a TlsObservation from the verified TLS session used by
that same exchange.

## Transport guarantees

- Apache HttpClient automatic redirects, retries, cookies and authentication are
  disabled.
- The request URI retains the approved host, so the HTTP Host header, TLS SNI and
  certificate hostname checks use the original domain.
- A request-scoped DNS resolver returns only the addresses approved by
  TargetUrlPolicy.
- The connected remote address is checked against the approved address set after
  the exchange.
- HTTPS uses the system trust store, TLS 1.2 or 1.3, and built-in plus client-side
  hostname verification.
- Connect, response and socket timeouts are finite.
- Response bodies are bounded. Redirect bodies use an additional 64 KiB cap,
  robots bodies a 512 KiB cap and sitemap responses a 5 MiB raw cap. Gzip sitemap
  parsing applies a separate 10 MiB uncompressed limit. Non-HTML page responses
  retain headers and transfer metadata without capturing the binary body.
- The request asks for identity encoding. A server that ignores this still returns a
  bounded raw body and retains its Content-Encoding evidence.

The first implementation creates a one-route connection manager for each hop. This
keeps each DNS pin isolated and prevents connection reuse across policy decisions.
A later optimization may pool connections only when the normalized host and complete
approved address set are identical and still fresh.

## Redirect guarantees

- Only 301, 302, 303, 307 and 308 are followed.
- Location is resolved against the previous normalized URI.
- DNS and IP policy run again before the next request.
- Redirect loops and the configured redirect budget produce stable errors.
- A rejected or failed later hop preserves observations from completed hops.
- A caller-supplied crawl guard can reject a redirect target before its request;
  the crawler uses it for host scope, robots decisions and sitemap scope.

## Evidence and redaction

Each HttpExchangeObservation records the URL, approved and connected addresses,
status, protocol, headers, body hash, bounded body, timing and truncation state.

Set-Cookie values, authentication headers, Location user information, query values
and fragments are removed from observation headers. The internal raw Location is
used only long enough to validate the next hop.

### TLS evidence

For every completed HTTPS hop, TlsObservation records:

- negotiated TLS protocol and cipher suite;
- peer host, peer port and session validity;
- successful trust-chain and hostname verification;
- the ordered X.509 peer certificate chain;
- subject, issuer, serial number and SHA-256 fingerprint for every certificate;
- signature and public-key algorithms;
- validity interval and validity at observation time;
- CA constraint, DNS/IP subject alternative names, key usage and extended-key-usage
  OIDs.

TLS data is captured from HttpClientContext before the request-scoped connection is
released. There is no second probe and no trust-all or hostname-verification bypass.
If trust validation, hostname verification or TLS negotiation fails, the hop produces
the stable TLS_FAILURE transport error and no successful TLS observation.

HTTP and TLS observations share scan ID, hop index, normalized URL and observation
time, so persistence can retain their exchange-level relationship.

## Orchestration integration

The fetcher is invoked by the durable seed task and by independently retryable page
tasks. Each task persists HTTP and TLS observations, stores oversized response bodies
through the ArtifactStore, runs page analysis and retains partial evidence when a
later redirect hop fails. Retry, lease recovery, cancellation and deadline handling
are implemented by the scan orchestrator.
