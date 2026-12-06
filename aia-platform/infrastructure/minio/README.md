# MinIO / S3 — object storage

S3-compatible storage for all binary artifacts (architecture doc §17, ADR-6).
MySQL stores metadata + object keys; bytes live in objects only.

## Buckets (created automatically by the `minio-init` compose job)

| Bucket | Contents |
|---|---|
| `aia-uploads` | candidate attachments, diagrams, documents |
| `aia-code` | code sources, test bundles, execution logs |
| `aia-replays` | compacted replay artifacts, session snapshots |
| `aia-reports` | generated PDFs, CSV exports |

## Rules (binding for future phases)

- Object keys: `org/{orgPublicId}/{domain}/{entityPublicId}/{artifact}` —
  never user-supplied filenames, never PII in keys.
- Browsers never receive bucket credentials; access is exclusively through
  API-issued pre-signed URLs (PUT ≤ 5 min, GET ≤ 15 min).
- No bucket is ever public.
- The application depends only on the `ObjectStoragePort` abstraction
  (S3-compatible API) — never on MinIO-specific features.

## Local access

- S3 API: <http://localhost:9000>
- Console: <http://localhost:9001> (credentials from `.env`)

## Image pinning

The compose file pins dated MinIO release tags instead of `latest`. To
upgrade, change the tag deliberately and verify the health check still passes.
