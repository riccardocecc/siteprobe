# Target URL security policy

TargetUrlPolicy is the mandatory gate for every seed URL and every redirect hop.
No public fetch is allowed to accept a raw URL directly.

## Invariants

- Only absolute HTTP and HTTPS URLs are accepted.
- URL user information is rejected.
- Effective ports must be in the configured allow list.
- Internationalized host names are converted to lowercase ASCII.
- Fragments are removed and dot segments are normalized.
- Every DNS answer must be public; one private or reserved address rejects the
  complete answer.
- IPv4, IPv6, loopback, link-local, private, documentation, multicast, transition
  and other special-use ranges are blocked.
- Redirect locations are resolved against the previous normalized target and run
  through the complete policy with a fresh DNS lookup.

## Fetcher requirement

ValidatedTarget contains the addresses approved by the policy. The HTTP transport
must connect only to one of these approved addresses while preserving the normalized
host for the HTTP Host header, TLS SNI and certificate verification.

A transport that asks the operating system to resolve the host again after policy
validation is not acceptable because it reopens a DNS-rebinding race.

## Error handling

TargetPolicyException exposes stable TargetPolicyErrorCode values. Messages remain
generic and never echo the complete input URL, because its query may contain secrets.
