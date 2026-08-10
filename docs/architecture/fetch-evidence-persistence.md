# Fetch evidence persistence

FetchEvidencePersistenceService persists one SecureFetchResult as a single database
transaction. HTTP exchanges, TLS sessions and certificate details keep their
original observation IDs and are linked by scan ID and hop index. Each TLS row also
has an explicit foreign key to its HTTP exchange.

## PostgreSQL model

Flyway migration V2 creates normalized tables for:

- HTTP exchange metadata, approved addresses and redacted headers;
- TLS session metadata;
- ordered X.509 certificate chains;
- DNS/IP SAN, key usage and extended-key-usage values.

Database constraints cover ranges, body placement and HTTP/TLS relationships.
Hibernate runs with schema validation, so incompatible mappings fail application
startup.

## Body placement

Captured response bodies up to `siteprobe.evidence.inline-body-max-bytes` are stored
in PostgreSQL. Larger bodies are written through the provider-neutral ArtifactStore
port and the HTTP row retains only the artifact ID, captured size and SHA-256.

The default LocalFileArtifactStore:

- writes below `siteprobe.evidence.artifact-directory`;
- rejects absolute paths, traversal and overwrites;
- validates the exact expected size while calculating SHA-256;
- stores artifact metadata in PostgreSQL;
- registers transaction rollback cleanup for newly created files;
- creates HMAC-SHA256 read URLs using `siteprobe.evidence.signed-url-secret`.

The artifact download endpoint that consumes the signed URL remains part of the
future report/artifact API. Deployments must replace the development signing secret through
`SITEPROBE_ARTIFACT_SIGNING_SECRET`. Object-storage implementations can replace the
local component without changing the persistence service.

PostgreSQL rows are fully atomic. Filesystem rollback uses transaction compensation;
a retention/orphan sweep remains necessary for process crashes between file creation
and transaction completion.

## Integrity rules

Before writing, the service verifies that:

- every observation belongs to the same scan;
- HTTP hop indexes and observation IDs are unique;
- every TLS observation has a matching HTTP scan, hop and URL;
- captured HTTP body bytes match their observation SHA-256;
- artifact SHA-256 matches the HTTP observation after storage.

Invalid evidence is rejected before persistence. Database or artifact failures roll
back the complete fetch chain.

## Static-analysis hand-off

After a page's final HTTP/TLS chain is persisted, its independently leased
`CRAWL_PAGE` task parses the captured HTML and writes page, DOM and page-finding
rows before succeeding. When no crawl work remains, an idempotent
`CONSISTENCY_SITE` task enters `CONSOLIDATING`, evaluates the persisted crawl graph
and writes site findings before marking the scan terminal. A failure cannot leave
the scan marked completed with missing findings.
