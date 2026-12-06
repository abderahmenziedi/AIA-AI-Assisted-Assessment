# AIA Design System — "AIA Signal"

> Authoritative reference: `docs/architecture/01-product-system-architecture.md` §21.
> This document describes the design system **as implemented** in the Angular frontend.

AIA is an assessment intelligence platform. The visual language, "AIA Signal",
serves one product promise: **less noise, more signal**. Every rule below exists
to make evidence readable and decisions easier — never to decorate.

Conceptual references (studied, not copied): Linear (precision/density), Vercel
(technical polish), Ashby (recruiting workflows), CodeSignal/HackerRank
(assessment environments), Metaview (interview intelligence).

---

## 1. Design principles

1. **Every screen answers a decision question.** Jobs → "which hiring processes
   are active?" Question Bank → "which content can I trust and reuse?" A screen
   that doesn't help a decision doesn't ship.
2. **Color encodes meaning, never decoration.** One accent (petrol/deep teal),
   a strict semantic palette, neutral everything else.
3. **States are designed, not defaulted.** Every list/detail surface ships a
   deliberate empty state (with a helpful action), a skeleton loading state and
   a human-readable error state with retry.
4. **Never fake functionality.** Unbuilt areas are hidden or explicitly marked
   "Soon" (dashed, non-interactive, excluded from tab order). No fabricated
   metrics, no placeholder numbers.
5. **Fact / Signal / Interpretation / Decision stay distinct.** Future scoring
   surfaces must always let the user traverse Score → Skill → Evidence → Source.
6. **Two density modes, never mixed on one surface**: *dense* (tables, funnels,
   audit) and *focused* (assessment player, report reading, auth).

## 2. Design tokens

All tokens are CSS custom properties with the `--aia-` prefix, defined in
`frontend/src/styles/_tokens.scss`. Light theme is the `:root` default; the dark
theme switches on `<html data-theme="dark">` (applied by `ThemeService`,
persisted as `aia.theme`, follows the OS in `system` mode).

### 2.1 Color

| Token | Role |
|---|---|
| `--aia-bg` | App background (warm off-white / deep slate) |
| `--aia-surface` | Panels, cards, table bodies, sidebar |
| `--aia-surface-raised` | Overlays: palette, toasts, drawers |
| `--aia-border` / `--aia-border-strong` | Hairlines / interactive borders |
| `--aia-text` / `--aia-text-secondary` / `--aia-text-muted` | Three-step text hierarchy |
| `--aia-accent` (+ `-hover`, `-subtle`, `-contrast`) | Petrol/teal. Primary actions, active nav, focus. Deliberately **not** AI-purple. |
| `--aia-positive` (`--aia-success`) | Evidence-positive, success |
| `--aia-warning` | Caution, paused |
| `--aia-negative` (`--aia-danger`) | Destructive, errors, evidence-negative |
| `--aia-info` | Neutral information, drafts |
| `--aia-integrity` | Reserved: integrity/fraud signals (violet-grey) |

Rules: the accent never becomes a background wash; status colors always ship
with a text label or icon (never color alone); `color-mix` with the semantic
color produces tints (no hardcoded pastel hexes).

### 2.2 Typography

- `--aia-font-sans`: Inter-first stack for UI.
- `--aia-font-mono`: JetBrains Mono-first stack for code, IDs, versions,
  scores and metric values — monospace numerals give scoring surfaces their
  technical character.
- Scale (`--aia-text-*`): 12 / 13 / 14 / 16 / 20 / 28. Body is 14; 28 is
  reserved for page titles and major results.
- Weights (`--aia-weight-*`): regular 400, medium 550, semibold 600, bold 650.
- Tracking: `--aia-tracking-tight` (-0.02em) for titles,
  `--aia-tracking-caps` (0.05em) for uppercase micro-labels.

### 2.3 Spacing, shape, elevation

- Spacing (`--aia-space-1…12`): 4px base scale (4, 8, 12, 16, 20, 24, 32, 40, 48).
- Radius: `sm` 4px, `md` 6px, `lg` 8px, `full` pill. Nothing rounder.
- Shadows: `--aia-shadow-subtle` (cards that need lift) and
  `--aia-shadow-overlay` (palette, toasts, drawers). Flat panels + hairline
  borders everywhere else; elevation is reserved for things that float.

### 2.4 Motion

- Durations: fast 120ms, base 180ms, slow 240ms; single ease curve `--aia-ease`.
- Motion communicates state (palette entry, toast entry, drawer slide, hover).
  No decorative/looping animation. `prefers-reduced-motion` collapses all
  transitions globally (`_base.scss`).

### 2.5 Layers

`--aia-z-sticky` 10 (top bar) < `--aia-z-drawer` 60 (mobile nav) <
`--aia-z-overlay` 80 (backdrops) < `--aia-z-palette` 90 < `--aia-z-toast` 100.

## 3. Component system

Primitives live in two places today:

- **Shared UI** (`app/shared/ui/`): `AiaIcon` (single stroke-based icon family,
  1.75px stroke, 24-grid, inherits `currentColor`), `CommandPalette` (+
  `CommandPaletteService`).
- **Styled primitives** (`rc-*` classes in
  `features/recruiter/recruiter-shared.scss`), used by all workspace pages:

| Primitive | Classes | Notes |
|---|---|---|
| Page scaffold | `rc-page`, `rc-page__header/title/subtitle` | Title + description + primary action; identity lives in content, not chrome |
| Buttons | `rc-btn` (+ `--primary`, `--ghost`, `--danger`, `--sm`) | 34px / 28px heights; primary = accent, exactly one per view |
| Badges | `rc-badge` (+ status modifiers) | Dot + label; dot color is semantic, label always present |
| Panel | `rc-panel` | Flat surface, hairline border, radius-lg; scrolls dense tables horizontally under 720px |
| Table | `rc-table` | Compact rows, uppercase micro-headers, hover + `focus-within` highlight, keyboard-activatable rows (`tabindex`, Enter) |
| Forms | `rc-field`, `rc-input`, `rc-select`, `rc-textarea`, `rc-field__error`, `rc-form-error` | Real labels (never placeholder-as-label), `aria-invalid`, inline errors |
| States | `rc-empty`, `rc-skeleton`, `rc-notice` | Deliberate empty/loading/info states |
| Misc | `rc-tag`, `rc-tags`, `rc-muted` | Skill/tech chips, muted text |

The equivalents of the classic component checklist map as: AiaButton→`rc-btn`,
AiaBadge/AiaStatus→`rc-badge`, AiaCard→`rc-panel`, AiaTable→`rc-table`,
AiaEmptyState→`rc-empty`, AiaSkeleton→`rc-skeleton`, AiaAlert→`rc-form-error`/
`rc-notice`, AiaToast→shell toasts, AiaCommandPalette→`aia-command-palette`.
Componentization into standalone Angular components continues opportunistically;
**no one-off variants** — if an `rc-*` primitive fits, it must be reused.

Not yet needed (and therefore not built): modal, drawer, tooltip, dropdown,
pagination beyond the jobs pattern, tabs beyond the workspace pattern,
timeline, progress. They are added the first time a real feature needs them,
following the rules in this document (modals only for destructive/short flows;
drawers for inspection; etc.).

## 4. Layout system

### 4.1 Workspace shell (`app/layout/app-shell`)

```
┌─────────────┬──────────────────────────────────────────────┐
│ Sidebar     │ Top bar (org · spacer · search ⌘K · theme)   │
│  brand      ├──────────────────────────────────────────────┤
│  WORKSPACE  │                                              │
│  LIBRARY    │  Routed content (rc-page, max 1080px)        │
│  ─────      │                                              │
│  Settings   │                                              │
│  user block │                                              │
└─────────────┴──────────────────────────────────────────────┘
```

- **Sidebar**: 232px expanded / 60px icon rail (collapse persisted as
  `aia.sidebar`). Groups: *Workspace* (Overview, Jobs, Question Bank,
  Candidates, Reports) and *Library* (Skills, Templates, Analytics); bottom
  area: Settings + user identity + sign-out. All entries are live links.
  The "Soon" mechanism (non-interactive `<span aria-disabled>`, out of tab
  order) remains available for future unbuilt areas.
- **Top bar**: minimal by rule — org context, global search affordance
  (`Ctrl K`), theme toggle. Page identity belongs to the content area; no
  duplicated titles or breadcrumbs in chrome.
- **Unauthenticated chrome**: brand + theme toggle only (auth surface).
- **Toasts**: bottom-right, `aria-live=polite`, semantic left border, short
  copy ("Pipeline published.").

### 4.2 Page structure

Every workspace page: `rc-page` → header (title, one-line description, primary
action) → optional toolbar (search/filters) → content (usually one `rc-panel`).
Detail pages lead with a back link (`← Jobs`) then title + status badge +
actions; the job workspace adds contextual tabs (Overview / Pipeline /
Candidates / Analytics / Settings).

### 4.3 Command palette

`Ctrl/Cmd+K` anywhere in the workspace. Sections: Recent (persisted per user),
Navigate, Actions. Keyboard-first: arrows + Enter + Esc; `role=dialog` +
combobox/listbox semantics with `aria-activedescendant`. It is the UX
foundation for global search — entity results (jobs, candidates, questions)
plug into the same surface when a search backend exists. No fake result rows.

## 5. Navigation architecture

- URL hierarchy mirrors the product:
  `/recruiter/overview | /jobs | /jobs/:id/(overview|pipeline|candidates|analytics|settings) | /questions | /questions/:id | /skills`.
  Surface partitions reserved: `/candidate/**`, `/interviewer/**`, `/admin/**`
  (guarded lazy routes with honest placeholders).
- Breadcrumbs appear only where hierarchy is deep (question editor:
  `Question Bank / <question>`); simple pages use a single back link.
- Every route sets a browser title (`… — AIA`).

## 6. Surface differentiation

| Surface | Chrome | Density | Status |
|---|---|---|---|
| Recruiter workspace | Sidebar + top bar | Dense | Live |
| Auth / public | Brand-only top bar, centered focused card, single subtle brand gradient (the only gradient in the product) | Focused | Live |
| Candidate assessment | No workspace chrome: assessment shell (progress + server timer + autosave status), calm and focused | Focused | Future phase (route partition reserved) |
| Admin console | Denser, more technical; audit explorer with detail drawer | Very dense | Future phase |

## 7. Accessibility (WCAG 2.2 AA target)

- Global visible focus: `:focus-visible` ring (`--aia-focus-ring`, 2px offset +
  2px accent) on every interactive element, light and dark.
- Semantic landmarks: `aside[aria-label]`, `nav[aria-label]`, `banner`, `main`;
  headings are hierarchical per page.
- Tables: `aria-label`, real `th`, keyboard-activatable rows.
- Forms: real `<label for>`, `aria-invalid`, `role=alert` for form-level
  errors, required indicators.
- Dialog/palette: `role=dialog aria-modal`, Esc to close, focus moves into the
  input on open.
- Disabled "Soon" items: `aria-disabled`, out of tab order, labelled.
- Color never carries meaning alone (badges = dot **+** label; timer states
  will pair color with weight/position).
- `prefers-reduced-motion` honored globally.

## 8. Responsive strategy

- **Desktop (>900px)** — primary experience. Sidebar expanded or icon rail.
- **Tablet/mobile (≤900px)** — sidebar becomes a slide-over drawer (hamburger
  in the top bar, scrim, Esc/scrim/navigation closes it, labels always shown);
  search collapses to an icon; stat grids drop to 2-up / 1-up.
- **≤720px** — dense `rc-table` panels scroll horizontally with a minimum
  content width instead of crushing columns; simple tables reflow naturally.
- Future pipeline builder and assessment player follow §52 of the product
  prompt: no desktop canvas squeezed onto phones; the candidate player is
  designed mobile-first when it ships.

## 9. Dark mode

First-class, not inverted: separate neutral ramps (deep slate bg `#0e1116`,
surfaces `#151a21`/`#1b212a`, borders `#262d38`/`#3a4351`), brighter accent
(`#2dd4bf`) with dark contrast text, raised semantic colors for contrast on
dark, its own shadow opacity. `color-scheme` is set so native controls match.
Verified per-screen in the design gate (login, overview, jobs, workspace,
pipeline, question bank/editor, skills, palette).

## 10. Score / evidence / AI rules (forward contract)

These rules bind future scoring, report and AI surfaces:

- A score never appears without denominator and context (`87 / 100` + skill
  breakdown + evidence counts) — monospace for values.
- Verdicts are Hire / Maybe / No Hire and always ship with "Review evidence".
- Evidence chips link to the original source (answer, code run, note).
- Integrity signals use `--aia-integrity`, presented as reviewable signals with
  severity — never as auto-verdicts.
- AI output is labelled ("AI-assisted summary", "Generated insight") with
  evidence/confidence; the product remains fully functional with AI disabled.
  No sparkle-purple AI styling, ever.
