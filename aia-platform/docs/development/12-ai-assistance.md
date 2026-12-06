# 12 - AI Assistance Layer (Groq)

Phase P12 adds an **optional intelligence layer** on top of the
deterministic pipeline. An LLM (Groq, OpenAI-compatible API) turns
persisted evaluation results into concise reading aids for recruiters —
without ever touching a score, a verdict or a decision.

Core philosophy, unchanged: **the deterministic engine is the source of
truth**. AI output is ephemeral derived data — explicit, explainable,
bounded, auditable, optional, and always labeled as AI-generated.

## 1. Scope

Enabled capabilities:

- **AI-assisted candidate summary** (workspace): structured strengths /
  weaknesses / attention areas + a short narrative, generated on demand
  from the application's persisted deterministic results.
- **AI-assisted QROC review suggestion**: for a free-text answer the
  deterministic matcher routed to `MANUAL_REVIEW_REQUIRED`, an advisory
  semantic similarity (`LIKELY_CORRECT` / `LIKELY_INCORRECT` /
  `UNCERTAIN`), a rationale and a reviewer focus. The deterministic
  matcher remains authoritative; uncertain cases stay
  `MANUAL_REVIEW_REQUIRED` until a human resolves the rubric.
- **AI status endpoint** so the frontend can show/hide AI affordances.

Deliberately **not** enabled in this phase:

- Question generation/recommendation into the bank (generative writes
  need their own review UX and validation design).
- Any candidate-facing AI output, any AI participation in scoring,
  verdicts, decisions, or any persistence of AI text next to
  authoritative tables.

## 2. Architecture

```
ai  (P12)                           optional interpretation layer
  ├── api/            AiAssistController + AiDtos
  ├── application/    AiSummaryService, QrocAssistService,
  │                   AiOutputParser, LlmPort (abstraction), LlmException
  └── infrastructure/ GroqAdapter (RestClient), LlmClientConfig, LlmProperties
```

Business services depend on `LlmPort`, never on the Groq API. The adapter
is the only class that knows the provider.

Dependency direction: `ai → scoring / workspace / common /
infrastructure`. Nothing depends on `ai` — the module graph stays
acyclic (ArchUnit-enforced). Cross-module reads go through the public
application APIs only:

- `ApplicationScoreResolver` — the same tenant-isolation gate as every
  scoring endpoint (foreign application id → 404, no existence hint).
- `ScoreViewAssembler` — the immutable P9 result view (read-only).
- `WorkspaceQueryService` / `DecisionService` — job context and the
  current decision value.
- `QrocReviewDataProvider` (new, scoring side) — the ONLY door to
  reviewer material: statement, expected answer, candidate answer, and
  only for a QROC question in `MANUAL_REVIEW_REQUIRED`.

## 3. Configuration

Environment-driven, disabled by default:

| Variable | Default | Purpose |
|---|---|---|
| `GROQ_ENABLED` | `false` | Master switch |
| `GROQ_API_KEY` | — | Backend-side only; never logged, never in API responses |
| `GROQ_MODEL` | `openai/gpt-oss-120b` | Model identifier |
| `GROQ_BASE_URL` | `https://api.groq.com/openai/v1` | OpenAI-compatible endpoint |
| `GROQ_CONNECT_TIMEOUT_MS` / `GROQ_READ_TIMEOUT_MS` | `5000` / `25000` | Bounded upstream calls |
| `GROQ_MAX_TOKENS` / `GROQ_TEMPERATURE` | `1200` / `0.2` | Bounded, stable output |
| `RATE_LIMIT_AI_ASSIST_USER` | `30` / hour | Per-recruiter cap bounding paid upstream cost (Redis fixed window) |

`application-prod.yml` provides no key default; production stays off
unless explicitly configured. `.env.example` carries placeholders only.

## 4. Endpoints

All under `/api/v1/orgs/{orgId}`, guarded by the new `AI_ASSIST_USE`
permission (seeded in `V11__ai_assistance.sql` for OWNER, ADMIN,
RECRUITER, INTERVIEWER — the roles that review or decide; candidates
never hold accounts).

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/ai/status` | `{enabled, model}` — never the key |
| `POST` | `/applications/{id}/ai-summary` | Structured summary of current results |
| `POST` | `/applications/{id}/ai-qroc-assist/{questionId}` | Advisory QROC suggestion |

Error contract (graceful degradation):

| Situation | HTTP | Code |
|---|---|---|
| Layer disabled / no key | 503 | `AI_DISABLED` |
| Upstream unreachable, timeout, 5xx, rate-limited, bad credentials | 503 | `AI_UNAVAILABLE` |
| Output failed schema validation | 502 | `AI_OUTPUT_INVALID` |
| No results yet / question not awaiting review | 409 | `AI_NOT_APPLICABLE` |
| Per-user AI rate limit | 429 | `RATE_LIMITED` |

The frontend maps these to: "AI summary unavailable. The deterministic
evaluation remains available."

## 5. Privacy & prompt minimization

Tenant isolation is resolved BEFORE any prompt is built. The summary
prompt carries deterministic facts only: job title/seniority, score
state, totals, thresholds, verdict, per-skill percentages, per-question
type/difficulty/status/percent, current decision value. **Never** sent:
candidate name, email, phone, answers, code, notes, decision reasons,
organization id. The QROC prompt carries the minimum evidence for that
single operation: statement, expected answer, candidate answer.

## 6. Output validation

Completions are requested as strict JSON (`response_format:
json_object`), then parsed and validated by `AiOutputParser`: required
fields, types, enum values, bounded arrays (≤ 8 items), length caps,
control-character stripping. Any violation → `AI_OUTPUT_INVALID`, the
payload is discarded, the failure is audited.

The system keeps three kinds of information distinct: SOURCE EVIDENCE
(immutable P7/P8 records), DETERMINISTIC RESULT (P9 engine), and
AI-GENERATED INTERPRETATION (P12, labeled, ephemeral).

## 7. Auditability

Every call writes an audit entry through the existing `AuditService`:
`AI_SUMMARY_GENERATED` / `AI_QROC_ASSIST_GENERATED` on success,
`AI_ASSIST_FAILED` on failure — metadata carries feature, model,
latency, target public id and outcome. Never logged: the API key,
prompts, completions, candidate PII.

## 8. Frontend

- `AiApiService` + models (`data/ai.api.ts`, `data/ai.models.ts`).
- Workspace: an **AI-assisted summary card** between the skills and
  evidence sections — "Generated with AI assistance" badge, provenance
  line (model + timestamp), calm fallback on failure, hidden when the
  layer is disabled.
- Evidence explorer: an **AI review suggestion** block on QROC answers
  awaiting manual review — similarity badge, rationale, reviewer focus,
  "Advisory only" note, sitting next to (never inside) the rubric
  editor.

## 9. Tests

- `AiOutputParserTest` — schema validation, sanitization, rejection of
  malformed/partial output.
- `GroqAdapterTest` — failure mapping (disabled, misconfigured, 401,
  429, 5xx, empty completion) with a mock HTTP server; the key only
  travels in the Authorization header.
- `AiSummaryServiceTest` — prompt contains the deterministic facts and
  **never** candidate PII; success/failure auditing; 409 when no
  results exist.
- `QrocAssistServiceTest` — advisory mapping; a non-reviewable question
  never reaches the LLM.
- `live-validation-p12.ps1` — end-to-end against the Docker stack:
  security (401/403/404), status contract, real generation against the
  live provider, schema of responses, deterministic score unchanged by
  AI calls, audit rows present.

## 10. Validation results (2026-08-24)

- Backend `mvn verify`: **193 tests green** (25 new AI tests), Checkstyle
  clean, SpotBugs clean (0 findings; P12 classes follow the existing
  targeted-exclusion convention with `List.copyOf` snapshots in records).
- Frontend: **177/177 unit tests green**, production build clean.
- Live suite: **14/18 checks pass**. The 4 remaining checks (live
  summary generation, live QROC suggestion, and the resulting
  `AI_*_GENERATED` audit rows) are blocked by one external cause: the
  `GROQ_API_KEY` supplied for the environment is rejected by Groq
  (`401 invalid_api_key`, reproduced with a direct call from inside the
  backend container). The failure path itself is verified live instead:
  `503 AI_UNAVAILABLE` with "deterministic evaluation remains
  available", scores/history untouched, and `AI_ASSIST_FAILED` audited
  with metadata only. Re-running `live-validation-p12.ps1` with a valid
  key in `.env` should turn all 18 checks green without any code change.
