# 11 - Recruiter Dashboard & Analytics

Phase P11 turns the operational records of P5–P10 into decision-support
information: an organization-wide analytics dashboard and a job-scoped
analytics tab. It is a **read-only aggregation layer** — nothing is
recalculated, forecast or fabricated, and no new operational tables are
created.

Core philosophy: less noise, more signal. Every metric has a formula,
every number must be trustworthy.

## 1. Scope

- `analytics` backend module: one controller, one query service holding
  every formula, one aggregation repository (portable JPQL, no native
  SQL).
- Recruiter APIs under `/api/v1/orgs/{orgId}/analytics/…` (overview,
  funnel, scores, decisions, skills, activity, jobs). The same API with
  `jobId` **is** the job-analytics API — no duplicate endpoint tree.
- Migration `V10__analytics_indexes.sql`: one covering index for
  cohort scans (see §7).
- Frontend: `/recruiter/analytics` (dashboard) and the ANALYTICS tab of
  the existing Job Workspace at `/recruiter/jobs/:jobId` — built from
  focused standalone components with URL-synchronized filters.

Out of scope (explicitly): AI predictions, recommendations, fraud
analytics, forecasting, exports, Elasticsearch or any external BI
tooling. Those belong to later phases.

## 2. Architecture

```
analytics  (P11)                    ── read-only aggregation layer
  ├── api/            AnalyticsController + AnalyticsDtos
  ├── application/    AnalyticsQueryService   (every formula lives here)
  └── infrastructure/ AnalyticsRepository     (JPQL aggregation queries)
```

Dependency direction: `analytics → candidate / session / scoring /
workspace / job / common`. Nothing depends on analytics, keeping the
module graph acyclic (ArchUnit-enforced).

Data sources (all pre-existing): `applications` (P6), `invitations`
(P6), `assessment_sessions` + `session_steps` (P7), `score_results` +
`skill_scores` (P9), `application_decisions` (P10), `jobs` (P4). No
duplicate candidate/application/score tables, no separate event store.

The controller never sees entities: every response is an explicit DTO
(`Overview`, `Funnel`, `ScoreAnalytics`, `DecisionAnalytics`,
`SkillAnalytics`, `ActivityItem`, `JobPerformanceRow`).

## 3. The cohort model

All metrics describe the **applications created in the selected
window** (the cohort). This single definition prevents the classic
dashboard lie where numerators and denominators come from different
populations (e.g. >100 % "conversion" because completions of an older
cohort land in a newer window).

Filters shared by every endpoint:

- `from` / `to` — inclusive dates. Default: last 30 days ending today.
  Maximum window: 400 days (`422 VALIDATION_ERROR` beyond, or when
  `from > to`).
- `jobId` — optional narrowing to one job. A foreign or unknown id
  resolves through the tenant-guarded `JobService.requireJob` to a
  plain `404` (no existence hints).

**Timezone**: timestamps are stored and compared in the backend clock
(UTC in the Docker deployment). A range `[from, to]` covers
`from 00:00:00` inclusive to `to + 1 day 00:00:00` exclusive in that
clock. The dashboard states this next to the period.

## 4. Formula reference (mandatory, P11 §43)

| Metric | Formula |
|---|---|
| Applications | count of applications created in the window (cohort) |
| Invited | cohort applications with ≥ 1 invitation |
| Started | cohort applications whose session has `startedAt` |
| Completed | cohort applications with a `COMPLETED` session |
| Expired | cohort applications with an `EXPIRED` session |
| Evaluated | cohort applications with ≥ 1 score result (any state) |
| Manual reviews | cohort applications whose **latest** score result is `MANUAL_REVIEW_REQUIRED` |
| Decided | cohort applications with ≥ 1 recorded decision |
| Completion rate | completed / started |
| Evaluation rate | evaluated / completed |
| Decision rate | decided / completed |
| Average score | AVG(`totalPercent`) of the **latest `COMPLETED`** score result per application |
| Score buckets | latest completed score per application, bucketed 0–20 / 21–40 / 41–60 / 61–80 / 81–100 (SQL `CASE`, database-side) |
| Score trend | weekly (ISO weeks, Monday) average of latest completed scores, keyed by calculation timestamp; rendered only when ≥ 2 weeks carry data |
| Hire / no-hire rate | latest `HIRE` (`NO_HIRE`) decisions / decided |
| Completion time | avg / median / P90 of `completedAt − startedAt` over the cohort's `COMPLETED` sessions (nearest-rank percentiles); `READY`/`IN_PROGRESS`/`EXPIRED` excluded |
| Funnel conversion | stage count / previous stage count |
| Job completion rate | completed / applications (per job row) |

Two invariants the whole phase is built around:

1. **Recalculations never double-count.** "Latest per application" is
   the correlated `MAX(id)` subquery pattern shared with P10's
   `JobApplicationSearchRepository` — one application contributes one
   score, however many times it was recalculated.
2. **Decision history never inflates.** Only the latest decision per
   application enters the distribution; a MAYBE→HIRE candidate is one
   HIRE, not one of each.

Honesty rules: every rate is `null` when its denominator is zero — the
API never fabricates a 0 % out of no data, and the UI renders `—` /
"No data" instead. Skills whose evidence awaits manual review
contribute **nothing** (never zero). `ABANDONED` does not exist as a
state (P7 decision) and is not invented here — `EXPIRED` is reported
instead.

## 5. Comparison ("vs previous period")

The overview carries a `previousPeriod` block: the same metrics over
the window of identical length immediately before the selected one (no
overlap). The KPI cards compute the delta client-side and only show a
trend when both sides are mathematically valid (non-null, non-zero
baseline) — otherwise they fall back to the context line
(`164 / 228 completed`).

## 6. API

All endpoints: `GET`, `@PreAuthorize("hasAuthority('REPORT_READ')")`
(seeded for OWNER / ADMIN / RECRUITER / INTERVIEWER since V2 — no new
permission invented), tenant context via the existing
`CurrentContext.requireOrganization()`. Analytics GETs are deliberately
**not audited** (P11 §46) — dashboards must not flood `audit_logs`.

```
GET /api/v1/orgs/{orgId}/analytics/overview   ?from&to&jobId
GET /api/v1/orgs/{orgId}/analytics/funnel     ?from&to&jobId
GET /api/v1/orgs/{orgId}/analytics/scores     ?from&to&jobId
GET /api/v1/orgs/{orgId}/analytics/decisions  ?from&to&jobId
GET /api/v1/orgs/{orgId}/analytics/skills     ?from&to&jobId
GET /api/v1/orgs/{orgId}/analytics/activity   ?from&to&jobId
GET /api/v1/orgs/{orgId}/analytics/jobs       ?from&to&sort&direction
```

Errors: `401` unauthenticated, `403` foreign organization path or
missing permission, `404` unknown/foreign `jobId`, `422` invalid
period. All documented in OpenAPI with schemas.

The job funnel additionally returns `steps`: the job's **real
snapshotted pipeline steps** (from P7 `session_steps`) with
reached/completed counts — stages are never hardcoded.

`/jobs` sorting is server-side: `applications | completion | score |
hires | recent`, `asc | desc` (default `applications desc`); null
metrics sort first ascending so honest no-data rows never win a
ranking. The frontend surfaces top-jobs only through this table —
no ranking is displayed for jobs below the visible evaluated counts,
and rows always show their sample size.

## 7. Performance & indexing

- Every metric is **one aggregate query** (`COUNT`/`AVG`/`SUM(CASE)`
  with `EXISTS` subqueries) — no per-candidate queries, no N+1, no
  client-side aggregation of raw rows.
- Bucketing happens in SQL (`SUM(CASE WHEN … THEN 1 END)`); only the
  five bucket counts travel to the client.
- The job table is a single `GROUP BY job` projection.
- JPQL only (portable across MySQL and the H2 test profile); the two
  Java-side computations are percentiles (no portable SQL percentile)
  and ISO-week grouping of the (small) weekly trend point set.
- `V10__analytics_indexes.sql` adds exactly one index:
  `idx_applications_org_created ON applications (org_id, created_at)` —
  every cohort query filters on this pair, and the previous index
  (`org_id, job_id, created_at`) only serves job-scoped requests.
  Existing indexes already cover the correlated subqueries
  (`score_results.application_id`, `application_decisions
  .application_id`, `assessment_sessions.application_id`,
  `invitations.application_id`).

## 8. Frontend

```
features/recruiter/analytics/
  analytics.models.ts        types + date-preset labels
  analytics.api.ts           HTTP client (one method per endpoint)
  analytics.store.ts         signals store (filters + forkJoin load)
  analytics-dashboard-page   toolbar, KPI grid, charts, activity, jobs
  components/
    kpi-grid                 premium KPI cards + valid-only trends
    funnel-chart             horizontal bars, conversion, drop-off
    score-distribution       histogram + weekly trend (≥ 2 weeks only)
    decision-distribution    segmented bar + rates
    skill-analytics          per-skill bars + "requires attention" (< 70 %)
    activity-feed            recent persisted events
    job-performance-table    sortable table → job analytics
features/recruiter/job-workspace/
  analytics-tab              job-scoped reuse of the same store
```

- **State**: signals store with `loading / loaded / empty / error`;
  data loads via one `forkJoin` per refresh (HTTP refresh button, no
  WebSocket).
- **URL state**: `range`, `from`/`to` (custom), `job` sync with query
  parameters — bookmarkable and shareable. Default preset (last 30
  days) keeps the URL clean.
- **Charts**: lightweight semantic HTML/CSS bars — no chart library
  added. Every chart has a text equivalent (real `<table>` semantics or
  screen-reader summaries), never color-only meaning, and honors
  `prefers-reduced-motion`.
- **Empty states**: empty organization → "Your analytics will appear
  here once candidates enter a hiring pipeline" + Create-a-job action;
  empty period → explicit empty-cohort notice; no score data → "No
  evaluated assessments in this period" (never "Average score: 0").
- **Navigation**: Analytics is a live Workspace nav item; job rows link
  to the job's ANALYTICS tab.

## 9. Security

- Authentication + `REPORT_READ` on every endpoint.
- Organization scope comes exclusively from the validated tenant
  context — `orgId` in the path must match the caller's membership
  (`403` otherwise); nothing is read from request bodies.
- `jobId` narrowing goes through `JobService.requireJob` → foreign ids
  are indistinguishable from nonexistent ones (`404`).
- Responses contain aggregates and public ids only — no candidate
  notes, no security metadata, no internal ids.

## 10. Testing

- Backend `AnalyticsTest` (integration, real H2 + JPQL): honest cohort
  formulas, funnel conversions, completion-time stats,
  recalculation/decision-history non-inflation, evaluated-evidence-only
  skill averages, review-state honesty, date-window filtering, invalid
  periods, job filtering + per-job table, anonymous/RBAC closure,
  tenant isolation (foreign org 403, foreign job 404).
- Frontend specs: dashboard rendering (KPIs, funnel, distributions,
  skills, activity, job table), loading skeletons, unavailable-metric
  rendering (`—`), empty organization/period, error + retry, date/job
  filters with URL sync, filter reset, URL-initialized state, job-table
  server-side sorting; job tab: job-scoped requests, real pipeline
  steps, empty job, preset reload.
- Live validation: `infrastructure/scripts/live-validation-p11.ps1`
  builds a deterministic fixture against the real Docker stack and
  asserts every documented number (see script header) —
  **31 checks against the real Docker stack, all passing**
  (2026-08-24, output: `live-validation-p11-output.log`).

## 11. Limitations

- No export (PDF/CSV) — deferred to the reporting phase by design.
- Score trend is weekly only; daily granularity would need denser data
  than the current sample sizes justify.
- Average review time for manual evaluations is not displayed: the P9
  data model records the evaluation, not a review-started timestamp,
  and inventing a start time would violate the honesty rules.
- Activity derives from four record types (completions, decisions,
  invitations, scores); stage moves appear in the P10 per-application
  timeline but not in the org-wide feed.
