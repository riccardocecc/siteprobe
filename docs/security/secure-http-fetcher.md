# Secure HTTP fetcher

SecureHttpFetcher follows a redirect chain one hop at a time. Every hop passes through
TargetUrlPolicy and produces an immutable HttpExchangeObservation.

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
- Response bodies are bounded. Redirect bodies use an additional 64 KiB cap.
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

## Evidence and redaction

Each HttpExchangeObservation records the URL, approved and connected addresses,
status, protocol, headers, body hash, bounded body, timing and truncation state.

Set-Cookie values, authentication headers, Location user information, query values
and fragments are removed from observation headers. The internal raw Location is
used only long enough to validate the next hop.

## Remaining WP2 work

- Capture certificate chain, issuer, SAN, validity, protocol and cipher observations.
- Persist HTTP/TLS observations and large bodies/artifacts.
- Add the asynchronous scan task that invokes the fetcher.
