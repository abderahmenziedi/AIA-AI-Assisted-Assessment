# AIA Code Execution Runner

Isolated execution worker for candidate code (architecture doc §14, ADR-7).

## What it does

1. Consumes `aia.execution.request` messages (public run id, language,
   storage refs, limits — never PII or internal ids).
2. Downloads the staged candidate source and the trusted test bundle from
   the `aia-code` bucket.
3. Executes the program in a **fresh, single-use Docker container**:
   no network, hard memory cap, one CPU, bounded PIDs, all capabilities
   dropped, `no-new-privileges`, read-only root FS with size-capped tmpfs,
   non-root user. The container is force-removed after every run.
4. Feeds each test case's stdin, compares normalized stdout, enforces the
   wall-clock time limit and an output byte cap.
5. Publishes one normalized `ExecutionResultV1` on `aia.execution.result`.
   Per-case detail for **visible** tests only — hidden tests are aggregate
   counts, and expected outputs/stdin fixtures never leave the runner.

## Languages

| Language   | Image                        | Model                       |
|------------|------------------------------|-----------------------------|
| PYTHON     | `python:3.12-alpine`         | program I/O (stdin/stdout)  |
| JAVASCRIPT | `node:22-alpine`             | program I/O (stdin/stdout)  |
| JAVA       | `eclipse-temurin:21-jdk-alpine` | `Main` class, compiled first |

Adding a language is a code change by design (`src/languages.ts`).

## Test bundle format (`aia-tests-v1`)

```json
{
  "format": "aia-tests-v1",
  "cases": [
    { "name": "adds two numbers", "hidden": false, "stdin": "1 2\n", "expectedStdout": "3\n" }
  ]
}
```

Bundles are trusted recruiter/system content referenced by
`code_tasks.test_bundle_ref` and stored in the `aia-code` bucket.

## Running

```bash
npm install
npm run build
npm start           # needs RabbitMQ, MinIO and a Docker daemon
npm test            # unit tests (no Docker required)
```

Via compose (from the repository root):

```bash
docker compose --profile runner up -d runner
```

Health: `GET :8090/healthz` → `{"status":"UP","docker":"UP","queue":"UP"}`.

## Security model

- The backend is the ONLY authorization authority; the runner never decides
  who may execute what.
- Execution containers have **no network** — exfiltration and lateral
  movement are cut at the infrastructure level.
- A resource breach maps to its precise status (`TIME_LIMIT_EXCEEDED`,
  `MEMORY_LIMIT_EXCEEDED`, `OUTPUT_LIMIT_EXCEEDED`); infrastructure faults
  are `SYSTEM_ERROR` and never blame the candidate.
- The Docker socket mount is the trade-off accepted for local development
  (ADR-7); production deployments should point `DOCKER_SOCKET` at a scoped
  socket proxy or a dedicated DinD/microVM engine.
