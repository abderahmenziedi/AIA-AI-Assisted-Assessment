# 09 - Deterministic Scoring & Evaluation Engine

Phase P9 turns the immutable evidence produced by the assessment runtime
(P7) and the code runner (P8) into explainable, reproducible scores: one
deterministic calculation over frozen evidence yields per-question scores,
per-skill aggregations, a weighted total and a verdict — every number
traceable to concrete evidence, every calculation persisted as an
immutable snapshot.

## 1. Scope

- `scoring` backend module: rules, aggregation, verdicts, snapshots,
  versioned configuration, manual rubric review, overrides.
- Recruiter APIs under
  `/api/v1/orgs/{orgId}/applications/{applicationId}/score` and job-scoped
  configuration under `/jobs/{jobId}/scoring-config`.
- Candidate-safe result at `/api/v1/candidate/sessions/{token}/result`.
- Migration `V8__scoring_engine.sql` (7 tables) + `SCORE_*` permissions.
- Frontend: recruiter evaluation page (drill-down + rubric editor) and the
  candidate result block on the completed-session screen.

Out of scope (explicitly): AI/LLM scoring, fraud or cheating detection,
adaptive interviews, live-interview scoring, recruiter analytics.

## 2. Core principles

1. **Deterministic** — same evidence + same configuration = the same
   result, always. No randomness, no wall-clock influence, no external
   calls, no unstable ordering. All arithmetic is `BigDecimal`
   (`ScoreMath`, scale 2, `HALF_UP`), never floating point.
2. **Evidence-first** — a score exists only because concrete immutable
   records justify it: the frozen answer snapshot, the pinned question
   version, the latest terminal code run, a saved manual evaluation.
   `score_evidence` links every question score to its records.
3. **Immutable snapshots** — a calculation persists one `score_results`
   row embedding the *exact* configuration used (`config_snapshot_json`).
   Recalculation always creates a **new** result; history is never
   rewritten and old results keep their own snapshot.
4. **No fabricated zeros** — a question that cannot be auto-evaluated is
   `MANUAL_REVIEW_REQUIRED` and *excluded* from totals (tracked by
   `evaluated_percent`), never silently scored 0. `score = 0` and
   `not scored` are different states.

## 3. Evaluation pipeline

```
session (COMPLETED/EXPIRED)
  ─▶ load frozen evidence (snapshot steps, question versions, answers,
     code runs, manual evaluations — bulk, no N+1)
  ─▶ resolve scoring configuration (latest version or built-in defaults)
  ─▶ evaluate each question with its explicit rule
  ─▶ aggregate per skill (question points × skill weight share)
  ─▶ apply configured skill weights  →  total = Σ(skill × weight)
  ─▶ apply explicit penalties (reason + actor, percent points)
  ─▶ verdict from versioned thresholds (or MANUAL_REVIEW)
  ─▶ persist immutable snapshot (result + questions + skills + evidence)
```

The pipeline is synchronous: it reads a handful of already-persisted rows
per session, so one transaction is fast and the API returns the fresh
result directly.

## 4. Scoring rules (strategy classes, no rule engine)

`QuestionScoringRule` implementations are pure, deterministic and
unit-tested in isolation:

| rule | question types | behaviour |
| --- | --- | --- |
| `QcmScoringRule` | QCM | versioned answer key; SINGLE = all-or-nothing; MULTIPLE = partial credit `max(0, (correct − wrong) / totalCorrect)`; unanswered = 0 (`UNANSWERED`) |
| `QrocScoringRule` | QROC | deterministic text match only: trim/case/whitespace-normalized comparison against `expectedAnswer` + `acceptedAnswers`; no match → `MANUAL_REVIEW_REQUIRED` (never a guess) |
| `CodeTestScoringRule` | CODE, DEBUG | latest terminal run: `passed / total` including hidden tests; no terminal run → manual review |
| `RubricScoringRule` | SYSTEM_DESIGN (+ any reviewable question) | consumes the saved `manual_evaluations` row; absent → `MANUAL_REVIEW_REQUIRED` |

Every evaluation records its `method` (`QCM_AUTO`, `QROC_AUTO`,
`CODE_TESTS`, `RUBRIC_MANUAL`, `NONE`) and a `detail_json` explaining the
outcome (selected vs correct options, matched text rule, pass counts,
criterion scores) so the recruiter always sees *why*.

## 5. Skills, weights, totals, verdicts

- Question points (from the pinned question version) are distributed over
  the question's skill mappings; skill percent = weighted average of its
  questions' percentages.
- Skill weights come from the job's scoring configuration (default weight
  1 when unconfigured). Weights are validated (`>= 0`, positive total) and
  normalized by their explicit sum — recruiter input is never silently
  altered.
- `total_percent = Σ(skill_percent × weight) / Σ(weight)`, kept alongside
  raw/max points, all `DECIMAL(8,2)`.
- Verdicts (`HIRE` / `MAYBE` / `NO_HIRE` / `MANUAL_REVIEW`) follow the
  versioned thresholds (defaults 80/60; validated `0 <= maybe < hire <=
  100`). While any question awaits review the verdict is `MANUAL_REVIEW`.

## 6. Database model (`V8__scoring_engine.sql`)

| table | purpose |
| --- | --- |
| `scoring_configs` | append-only config versions per job (`version_no`, `config_json`: weights, thresholds, rubric, default points) |
| `score_results` | one immutable row per calculation: status, verdict, totals, `config_snapshot_json`, `penalties_json`, actor |
| `question_scores` | per-question outcome inside one result (status, method, raw/max/percent, `detail_json`) |
| `skill_scores` | per-skill aggregation inside one result (percent, weight, weighted points) |
| `score_evidence` | links question scores to answers / code runs / manual evaluations |
| `manual_evaluations` | reviewer rubric submissions — separate from automatic results, replaced on re-submit, consumed by the next calculation |
| `score_overrides` | explicit verdict overrides (original + new verdict, mandatory reason, actor); at most one per result, original never deleted |

Conventions as everywhere: ULID `public_id`, denormalized `org_id` for
tenant checks, `DATETIME(3)` timestamps, `DECIMAL` scores.

## 7. Score states & lifecycle

`ScoreView.state`: `NOT_STARTED` (no calculation yet) →
`MANUAL_REVIEW_REQUIRED` (partial: some questions pending review) or
`COMPLETED`; `FAILED` is persisted if a calculation aborts. The first
calculation is `POST /score` (409 `SCORE_ALREADY_EXISTS` on repeat);
every later run is `POST /score/recalculate` — same evidence, the
*current* configuration, optional explicit penalties — producing a new
result version. The full history rides along in every `ScoreView`.

Manual review flow: the evidence view flags reviewable questions and
serves their rubric; `PUT /questions/{id}/manual-evaluation` validates the
submission against the rubric (unknown/missing criteria → 422
`RUBRIC_INVALID`; non-reviewable questions → 409
`QUESTION_NOT_REVIEWABLE`) and the next recalculation folds the manual
score in as `RUBRIC_MANUAL`.

Penalties are never implicit: each needs a reason and is applied in
percent points, attributed to the acting user and embedded in the result
snapshot. Overrides (`POST /score/override`) record original verdict, new
verdict, mandatory reason and actor — displayed as a manual override,
refused once one exists.

## 8. APIs

| endpoint | permission | notes |
| --- | --- | --- |
| `GET .../score` | `SCORE_READ` | current state + skills + questions + history |
| `POST .../score` | `SCORE_CALCULATE` | first calculation (201) |
| `POST .../score/recalculate` | `SCORE_RECALCULATE` | new immutable version, optional penalties |
| `GET .../score/evidence` | `SCORE_READ` | per-question drill-down (recruiter-only) |
| `PUT .../questions/{id}/manual-evaluation` | `SCORE_REVIEW` | rubric submission |
| `POST .../score/override` | `SCORE_OVERRIDE` | verdict override |
| `GET/PUT .../jobs/{id}/scoring-config` | `SCORE_READ` / `SCORE_CALCULATE` | effective config / next version |
| `GET /candidate/sessions/{token}/result` | token only | candidate-safe aggregate |

Permission seeding: ORG_ADMIN gets all five `SCORE_*` permissions,
RECRUITER everything but `SCORE_OVERRIDE`, INTERVIEWER only `SCORE_READ` +
`SCORE_REVIEW`. Tenant isolation resolves application → job →
organization on every call; foreign org paths are 403, foreign ids inside
the caller's org a neutral 404.

**Candidate safety**: the result endpoint returns `PENDING` until a fully
evaluated (`COMPLETED`) result exists, then only the overall percent and
per-skill percentages. Never verdicts, thresholds, answer keys, hidden
tests, penalties, notes or configuration.

## 9. Audit

`SCORE_CALCULATION_STARTED`, `SCORE_CALCULATED`, `SCORE_RECALCULATED`,
`SCORE_CALCULATION_FAILED`, `MANUAL_RUBRIC_SCORED`,
`MANUAL_SCORE_OVERRIDE`, `SCORING_CONFIG_UPDATED` — metadata carries
public ids, statuses, verdicts and aggregate totals only; candidate
answers, source code and answer keys are never logged.

## 10. Frontend

- **Recruiter evaluation page** (`/recruiter/applications/:id/evaluation`):
  overall score card with verdict badge and thresholds, skill breakdown
  with progress bars, per-question table with drill-down into evidence
  (frozen answer, rule explanation, code-run outcome), rubric editor for
  reviewable questions, penalties + recalculation form, override dialog,
  immutable history list. All states handled: not started, calculating,
  partial/manual review, completed, failed, error.
- **Candidate completed screen**: once the evaluation is complete the
  candidate sees the overall percentage and per-skill bars (the
  candidate-safe endpoint) — nothing else.

## 11. Testing & validation

- `ScoringRulesTest` — pure unit tests for every rule, partial credit,
  normalization, aggregation precision and the **mandatory determinism
  test** (same input, repeated evaluation, identical output).
- `ScoringEngineTest` — end-to-end: full lifecycle with real sessions,
  manual review + rubric completion, config versions, thresholds,
  penalties, override, RBAC, tenant isolation, candidate safety, audit.
- Frontend specs for the API service, the evaluation page states and the
  candidate result rendering.
- `infrastructure/scripts/live-validation-p9.ps1` — 39 checks against the
  running stack covering the whole matrix (all passing).
