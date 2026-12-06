# AIA Product UX Map

Screen-by-screen inventory of the product. **Status** distinguishes what is
implemented today from surfaces whose UX is specified for later phases — the
platform never fakes the difference in the UI (unbuilt areas are hidden or
marked "Soon").

Common conventions (see `AIA-DESIGN-SYSTEM.md`): every implemented list/detail
screen ships designed empty / loading (skeleton) / error (retry) states;
desktop-first with the responsive rules of §8; all screens support light and
dark themes.

---

## 1. Authentication — **Live**

- **Purpose**: enter the workspace. No marketing inside the app.
- **User**: recruiter/interviewer/admin (guest).
- **Layout**: brand-only top bar; centered focused card on the product's single
  subtle brand-gradient background. Login: email + password (show/hide),
  inline validation, server error banner, link to register. Register adds full
  name + confirmation; a personal workspace is created automatically.
- **Primary action**: Sign in / Create account.
- **States**: field errors inline; server errors as `role=alert` banner;
  submitting state on the button with spinner.
- **Responsive**: single card, works at any width.

## 2. Recruiter overview (dashboard) — **Live**

- **Purpose**: "What needs my attention, and where do I jump back in?"
- **User**: recruiter.
- **Layout**: greeting header (time-of-day + first name, org subtitle) → four
  stat tiles (Open jobs, Total jobs, Questions, Skills — all real counts, each
  linking to its area) → two panels: Recent jobs, Recent questions (5 most
  recently updated, row links) → quiet roadmap note.
- **Primary action**: contextual (Create a job / Create a question in empty states).
- **Information hierarchy**: attention numbers → recent work → nothing else.
  No vanity charts; candidate/report/attention widgets appear only when those
  modules produce real data.
- **States**: brand-new workspace gets a dedicated onboarding empty state with
  dual CTA; skeleton tiles/rows while loading; error banner with retry.
- **Responsive**: tiles 4→2→1, panels stack.

## 3. Jobs list — **Live**

- **Purpose**: which hiring processes are active, and in what state?
- **Layout**: header (+ New job) → toolbar (title search, status filter,
  archived toggle) → dense table: Title(+location) · Status badge · Pipeline
  state · Candidates (— until the module exists) · Updated; sortable title/
  updated; pagination.
- **Interactions**: full-row click/Enter opens the job workspace; hover +
  focus-within highlight.
- **States**: designed empty ("No jobs yet" + CTA), filtered-empty, skeleton
  rows, error + retry.

## 4. Job workspace — **Live**

- **Purpose**: hub for one job.
- **Layout**: back link → title + lifecycle badge + primary lifecycle action
  (e.g. Open job) → contextual tabs: Overview / Pipeline / Candidates /
  Analytics / Settings.
- **Job overview tab**: description panel + profile rail (seniority, location,
  salary, created, stack chips) + pipeline status card with jump-in action.
  Focused on this job; no dashboard duplication.
- **Candidates tab**: enriched application list with server-side search,
  filters, sorting, pagination and honest per-job metrics.
- **Analytics tab**: job-scoped funnel, score distribution, decision and
  skill analytics over evaluated evidence only.

## 5. Pipeline builder — **Live**

- **Purpose**: how is this job's assessment structured?
- **Layout**: pipeline header (name, Draft/Active + version badge, Save as
  template affordance) → vertical step list (numbered cards: type select,
  title, duration, reorder/remove) → footer actions (Add step, Discard draft,
  Save draft, Activate) → version history table (version, state, steps,
  published date, view).
- **Versioning UX**: active versions are immutable; editing spins a new draft —
  communicated with a calm notice, not an alarming modal. Question bindings
  per step (fixed/pool) come from the bank.
- **States**: no-pipeline empty state (create with name), no-steps empty state,
  inline validation on step titles, disabled Save/Activate until valid.

## 6. Question bank — **Live**

- **Purpose**: which assessment content can I trust and reuse?
- **Layout**: header (+ New question) → filter row (title search, type,
  difficulty, skill, lifecycle, tag) → dense table: Title · Type · Difficulty ·
  Skills · Version (mono) · Status · Updated.
- **Interactions**: row opens the question studio; filters combine server-side.
- **States**: designed empty + CTA, filtered-empty, skeletons, error + retry.

## 7. Question studio (editor) — **Live**

- **Purpose**: author versioned assessment content without a giant form.
- **Layout**: type chooser first (five cards: QCM / QROC / Code / Debug /
  System design — the editor transforms per type, irrelevant controls never
  render) → breadcrumb + title header with Draft/version badge → actions
  (Preview, Save draft, Publish) → sectioned content column (Content;
  type-specific: Options & answer key / Expected answer / Code task / Expected
  behavior / Deliverable) → metadata (skills with weights, tags, anti-cheat
  level, difficulty) → version history.
- **Versioning UX**: published versions are immutable; editing creates a new
  draft (calm informational message). Version list: current published, draft,
  historical.
- **Candidate preview**: renders exactly the candidate-visible content and
  never exposes answer keys, hidden tests or scoring metadata.
- **States**: publish validation errors as a field-listing banner; conflict
  and permission errors human-readable.

## 8. Skills — **Live**

- **Purpose**: lightweight competency taxonomy.
- **Layout**: header → search → table (Skill, Category, Status) with inline
  create/edit form; archive/restore.
- Deliberately not a heavy taxonomy UI.

## 9. Candidates (workspace-wide) — **Live**

Filterable table (Candidate · Job · Stage · Status · Last activity) with
server-side search; candidate detail page groups every application of one
person with invitation controls and workspace links.

## 10. Candidate detail & application workspace — **Live**

Per architecture §21.5, delivered as the application workspace: identity bar
→ assessment progress → score with skill breakdown → evidence explorer
(Skill → Question → Answer → Evaluation → Evidence) → manual review →
internal notes → decision block (Hire / Maybe / No Hire with guard rails) →
decision history → derived activity timeline. Optional AI-assisted summary
and advisory QROC suggestions, clearly labeled as AI-generated.

## 11. Reports — **Live**

Two complementary surfaces:

- **Applications CSV export** (`/recruiter/reports`): filter by job and by an
  inclusive creation-date window, then download a 12-column CSV (one row per
  application, newest first; latest score/verdict and latest decision
  snapshots; capped at 5000 rows). Every export is audited
  (`REPORT_EXPORTED` with filter + row count, never the content). An info
  panel documents the columns and snapshot semantics in-product.
- **Printable evaluation report** (`/recruiter/applications/:id/report`):
  a chrome-free, print-optimized per-candidate document — identity, job,
  override-aware verdict and score, skill breakdown, per-question results,
  decision history, labeled AI summary when enabled, generation timestamp
  and an advisory footer. Printed via the browser (`window.print()`).

The evidence-first review surface remains the application workspace (§10);
Score → Evidence is the core traversal — never "AI thinks this candidate is
good." Async PDF generation stays a documented future perspective.

## 12. Analytics — **Live**

Organization dashboard + job-scoped analytics tab: cohort KPIs with
previous-period baseline, hiring funnel with real pipeline steps, latest-
score-only distributions and trends, decision analytics that history never
inflates, skill averages over evaluated evidence only, completion-time
statistics, recent activity, URL-shareable filters, honest empty states.

## 13. Admin console — **Future** (`/admin` partition reserved)

Denser and more technical than the recruiter UI: organizations, users, roles/
permission matrix, audit, integrity review queue, system health, configuration.

## 14. Admin audit log — **Future**

Professional audit explorer: Timestamp · Actor · Action · Entity · Org ·
Result; filters (actor, action, entity, date); detail drawer with event
metadata, correlation id, before/after where appropriate. Secrets never
rendered.

## 15. Candidate invitation — **Live** (public `/candidate/invitations/:token`)

Minimal, professional, trustworthy: org + role, what to expect (stages,
estimated time), before-you-begin checklist, one primary action (Start
assessment). Uses the auth surface's focused single-card language. Expired,
revoked and already-used tokens get dedicated calm states.

## 16. Candidate assessment player — **Live** (public `/candidate/sessions/:token`)

Focused shell (no workspace chrome): top = brand, assessment title, step
progress, server-synced timer (calm → amber at warning → strong at critical,
no anxiety animation); center = one task at a time (QCM, QROC, code, system
design); bottom = navigation + autosave status ("Saved just now" / "Saving…"
/ "Connection lost — retrying"; candidate input is never silently lost).
Code steps: the editor dominates, Run visible tests vs Submit made explicit,
per-test results for visible tests only. Completion ends on a safe result
page — never internal scoring detail.

## 17. Live interview room — **Future**

Three-zone layout: media strip, collaborative editor center, tabbed right rail
(question script / scorecard / notes / evidence), room header with timer and
host controls. The interviewer never loses access to structured scoring.
**Documented future perspective — not implemented.**

## 18. Decision center — **Partially live**

Decision recording with required rationale, guard rails and an append-only
decision history live in the application workspace (§10); verdicts always
expand to evidence. The side-by-side comparison view (≤4 candidates,
skill-by-skill deltas) remains a future perspective.

## 19. Pipeline templates — **Live** (`/recruiter/templates`)

Reusable pipeline definitions, snapshotted from any pipeline version (the
builder's "save as template" action, with an optional description). The page
lists templates newest-first with skeleton / error-retry / empty states,
expands a row lazily for the step detail (type badge, title, duration), and
deletes after an inline confirmation. Templates are consumed at pipeline
creation via the template picker; deleting a template never affects
pipelines already created from it (they hold a copy).

## 20. Workspace settings — **Live** (`/recruiter/settings`)

Single-page settings hub: **Organization** (rename form, gated on the
OWNER/ADMIN role from `/me`; a 403 surfaces as "Only owners and admins can
rename the organization."), read-only **Members** table, **AI assistance**
status (enabled/disabled + model, with an honest "configured by the platform
administrator" note), **Account** (identity + sign-out) and **Appearance**
(Light / Dark / System on the existing theme service). A successful rename
refreshes the session so the new org name propagates without a reload.

---

## Route map (implemented)

| Route | Screen |
|---|---|
| `/auth/login`, `/auth/register` | Authentication |
| `/recruiter` → `/recruiter/overview` | Overview |
| `/recruiter/jobs`, `/recruiter/jobs/new` | Jobs list, job creation |
| `/recruiter/jobs/:id/(overview|pipeline|candidates|analytics|settings)` | Job workspace |
| `/recruiter/questions`, `/recruiter/questions/new`, `/recruiter/questions/:id` | Question bank & studio |
| `/recruiter/skills` | Skills |
| `/recruiter/candidates`, `/recruiter/candidates/:id` | Candidates list & detail |
| `/recruiter/applications/:id` | Application workspace (score, evidence, notes, decisions, AI assistance) |
| `/recruiter/applications/:id/evaluation` | Evaluation focus view |
| `/recruiter/applications/:id/report` | Printable evaluation report (chrome-free) |
| `/recruiter/templates` | Pipeline templates |
| `/recruiter/reports` | Reports (applications CSV export) |
| `/recruiter/settings` | Workspace settings |
| `/recruiter/analytics` | Organization analytics dashboard |
| `/candidate/invitations/:token` | Public invitation landing |
| `/candidate/sessions/:token` | Public assessment player |
| `/candidate/**`, `/interviewer/**`, `/admin/**` | Reserved partitions (honest placeholders) |
