# Docker development environment

The root `docker-compose.yml` defines the full local environment:

| Service | Image (pinned) | Ports | Purpose |
|---|---|---|---|
| `mysql` | `mysql:8.4` | 3306 | source of truth |
| `redis` | `redis:7.4-alpine` | 6379 | cache / rate-limit / presence |
| `rabbitmq` | `rabbitmq:4.1-management-alpine` | 5672, 15672 | async work transport |
| `minio` | `minio/minio:RELEASE.2025-04-22…` | 9000, 9001 | S3-compatible storage |
| `minio-init` | `minio/mc:RELEASE.2025-04-16…` | — | one-shot bucket creation |
| `backend` | built from `backend/Dockerfile` | 8080 | Spring Boot API |
| `frontend` | built from `frontend/Dockerfile` | 4200 | Angular app (nginx) |
| `runner` | built from `runner/Dockerfile`, profile-gated | 8090 (health) | isolated code execution service (P8) |

All services have health checks except one-shot jobs; the runner is
profile-gated (`--profile runner`) so the hostile-code boundary only starts
on demand.
Versions are pinned deliberately — never use `latest` here.

Common commands:

```bash
docker compose up -d                  # infrastructure + backend + frontend
docker compose up -d mysql redis rabbitmq minio minio-init   # infra only
docker compose ps                     # status + health
docker compose logs -f backend        # follow API logs
docker compose down                   # stop (keeps volumes)
docker compose down -v                # stop + wipe data
```
