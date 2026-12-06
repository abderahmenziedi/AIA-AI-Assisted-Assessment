# AIA full application demo

This runbook is the presenter script for the Acadelys Interview Automator
(AIA) demo. It follows the product lifecycle from authentication to hiring
decision and includes the live video interview scenario.

## Choose your demo persona

Use the section that matches the person you want to present. The recruiter
account is the main demo account created by the seed script. Interviewers use
the same authenticated workspace but focus on the live-room workflow.

### I'm a recruiter

**I sign in with:** the generated recruiter email and `Demo!23456`.
The seed script prints the exact recruiter, interviewer, and admin email
addresses after each run. Copy those generated addresses rather than using a
placeholder or an address from an earlier run.

**My features:**

- Overview dashboard
- Jobs and hiring pipelines
- Question bank and reusable templates
- Candidate list and candidate workspaces
- Explainable scores: **Score → Skill → Evidence → Original answer**
- Internal notes and decision history
- AI-assisted QROC manual review
- Integrity and fraud-signal review
- Organization analytics and job analytics
- CSV and PDF reports
- Live-interview scheduling

**My demo path:**

1. Sign in at `/auth/login`.
2. Open **Overview**.
3. Open **Jobs → Senior Backend Engineer**.
4. Open **Candidates** and select Alice Fontaine.
5. Review the score, skills, evidence, notes, decision, and evaluation report.
6. Select Sara Mansouri to demonstrate manual review and AI assistance.
7. Open **Analytics**, then **Reports**.
8. Schedule a live interview from a candidate workspace.

### I'm an interviewer

**I sign in with:** an authenticated interviewer account, or the seeded
recruiter account when demonstrating locally.

**My features:**

- Live interview list
- Interview lobby
- Candidate presence
- Video and microphone controls
- Participants list
- Interview timer
- Chat
- Collaborative code editor
- Pause, resume, and end controls
- Post-interview candidate evaluation

**My demo path:**

1. Sign in and open `/interviewer/interviews`.
2. Select a scheduled interview.
3. Click **Open lobby**.
4. Ask the candidate to open their token link in a second browser window.
5. Wait for the candidate to appear in the participants list.
6. Click **Start Interview**.
7. Demonstrate video, mute/unmute, camera on/off, chat, and collaborative
   editing.
8. Click **Pause**, then **Resume**.
9. Click **End Interview** and confirm the candidate sees the ended state.

### I'm a candidate

**I sign in with:** I do not use email/password. My invitation or
live-interview link is my credential.

**My features:**

- Invitation landing page
- Assessment acceptance
- Timed assessment session
- QCM, QROC, and code questions
- Autosaved answers
- Secure code execution
- Integrity-signal monitoring
- Live-interview waiting room
- Live interview status updates

**My demo path:**

1. Open the invitation link in a private browser window.
2. Accept the assessment invitation.
3. Complete one QCM question.
4. Submit a QROC answer.
5. Run code and show the result.
6. Refresh to demonstrate session recovery and autosaved progress.
7. Open the live-interview token link.
8. Wait in the room until the interviewer starts the interview.
9. Confirm the live, paused, resumed, and ended states.

### I'm an admin

**I sign in with:** an account that has admin permissions.

**My features:**

- User administration
- Organization administration
- System data visibility
- Tenant-scoped access control

**My demo path:**

1. Sign in and open `/admin`.
2. Review users and organization access.
3. Demonstrate that users only access data allowed by their organization
   and role.
4. Return to the recruiter workspace.

### I'm a hiring manager or owner

**I sign in with:** an authenticated recruiter/owner account.

**My features:**

- Candidate comparison
- Skill and score analytics
- Hiring decisions
- Certified evaluation reports
- Exportable hiring data

**My demo path:**

1. Open **Candidates**.
2. Compare Alice, Yassine, Marc, Sara, and Omar.
3. Review the evidence behind each score.
4. Record or update a decision.
5. Open **Analytics** to compare the hiring funnel.
6. Export a CSV and PDF report.

## Persona-to-feature map

| Persona | Start here | Main demo outcome |
|---|---|---|
| Recruiter | `/recruiter/overview` | Manage the complete hiring workflow |
| Interviewer | `/interviewer/interviews` | Run a live video interview |
| Candidate | Invitation or `/candidate/live/:token` | Complete an assessment or join an interview |
| Admin | `/admin` | Govern users, organizations, and access |
| Hiring manager/owner | `/recruiter/candidates` | Make evidence-based hiring decisions |

## 1. Start the demo

From the repository root, start the local stack:

```powershell
Copy-Item .env.example .env
docker compose up -d
.\infrastructure\scripts\demo-aia-e2e.ps1
```

The seed script creates a new timestamped organization on every run. Keep its
final output open: it contains the generated recruiter email, password,
organization ID, job IDs, and application IDs.

Open <http://localhost:4200>. The standard demo password generated by the
script is `Demo!23456`; always use the email printed by the current run.

## 2. Authentication and workspace entry

**Presenter goal:** show that the platform is protected and that the
authenticated user enters the correct workspace.

1. Open `/auth/login`.
2. Enter the generated **Recruiter login** email and `Demo!23456`.
3. Click **Sign in**.
4. Show the organization context, theme control, search/command palette, and
   collapsible sidebar.
5. Open **Settings** briefly to show the authenticated workspace preferences,
   then return to **Overview**.
6. Use **Sign out** at the end of the session to demonstrate session exit.

The recruiter uses email/password. Candidates do not create an account: an
invitation or live-interview token is their credential.

## 3. Overview and hiring cockpit

Open `/recruiter/overview`.

Demonstrate:

1. Workspace greeting and summary cards.
2. Total jobs, candidates, and pending invitations.
3. Recently updated jobs.
4. Recently updated questions.
5. The link to the analytics dashboard.

Say: “The overview is the entry point; operational decisions are made in the
job workspace and candidate workspace.”

## 4. Jobs, pipeline, and question bank

### Jobs and pipeline

1. Open **Jobs** (`/recruiter/jobs`).
2. Open **Senior Backend Engineer** from the seeded dataset.
3. Show the job status and active pipeline badge.
4. Visit the **Overview**, **Pipeline**, **Candidates**, and **Analytics** tabs.
5. Explain that pipeline versions are activated and then pinned into candidate
   sessions, so later job edits do not rewrite an assessment already in
   progress.

### Question bank

1. Open **Question Bank** (`/recruiter/questions`).
2. Show the published QCM, CODE, and QROC questions.
3. Open one question to show its type, skill, version, and publish state.
4. Open **New question** to demonstrate the authoring entry point, but do not
   publish a replacement during the main demo.

Presenter message: “Questions are reusable, versioned evidence sources. The
score is calculated from the exact version used by the candidate.”

## 5. Candidate invitation and assessment

The seed script creates five synthetic candidates:

| Candidate | Demo state | What to show |
|---|---|---|
| Alice Fontaine | Strong, HIRE | Completed assessment and positive decision |
| Yassine Ben Ali | Medium, MAYBE | Intermediate score and decision |
| Marc Dubois | Weak, NO_HIRE | Low score and explainable evidence |
| Sara Mansouri | Manual review required | QROC answer and AI-assisted review |
| Omar Trabelsi | In progress | Incomplete session and pipeline state |

1. Open **Candidates** (`/recruiter/candidates`).
2. Open Alice Fontaine first.
3. Show the candidate identity, job, assessment state, score, verdict, and
   current decision.
4. Open the pipeline progress section.
5. Open a skill card and follow the evidence chain:
   **Score → Skill → Evidence → Original answer**.
6. Add an internal note and show the activity timeline.
7. Open **Full evaluation** to show the detailed evaluation surface.
8. Open **Evaluation report** to show the print-optimized report.
9. Repeat the workspace with Sara Mansouri to demonstrate a pending QROC
   manual review and optional AI assistance.
10. Open Omar Trabelsi to show an assessment that is still in progress.

When presenting candidate access, explain that the candidate opens the
invitation URL, accepts the invitation, and completes the assessment without a
recruiter account.

## 6. Live video interview — complete demo sequence

This is the recommended two-browser demonstration. Use one browser window for
the recruiter/interviewer and a private/incognito window for the candidate.
Allow camera and microphone access when the browser asks.

### Schedule the interview

1. In the recruiter candidate workspace, open a candidate whose application
   status is **Accepted**. A candidate must first accept the assessment
   invitation; scheduling an interview for an invited-but-not-accepted
   application is rejected by the backend.
2. Click **Schedule live interview**. If an interview already exists, the
   workspace opens the existing room instead of creating a duplicate.
3. Confirm that the interview is now available from
   `/interviewer/interviews`.
4. Copy the candidate live-interview link/token from the invitation or the
   seeded interview record. Do not expose a recruiter access token.

### Candidate waiting room

1. Open the candidate link in the private window:
   `/candidate/live/:token`.
2. Show **Your interview has not opened yet** if the interviewer has not opened
   the lobby.
3. Once the interviewer opens the lobby, show **You are in the waiting room**.
4. Keep this page visible while switching to the interviewer window.

### Interviewer room

1. Open **Live Interviews** in the authenticated window.
2. Click the interview row.
3. Show the room header: job, candidate, elapsed/remaining time, and status.
4. Click **Open lobby**.
5. Return to the candidate window and show that the candidate is waiting.
6. Return to the room and show the participant list with the candidate joined.
7. Click **Start Interview**.
8. In both windows, show the live state and video tiles.
9. Demonstrate **Mute/Unmute** and **Turn camera off/on**.
10. Use the **Chat** tab to send a short message such as “Please introduce
    yourself.”
11. If the room has an editor tab, type a small code prompt or pseudocode
    together and show the collaborative interview workspace.
12. Click **Pause**, show the paused state in the candidate window, then click
    **Resume**.
13. Click **End Interview** and confirm the action.
14. Verify that the candidate sees **The interview has ended**.

Presenter message: “The room state is explicit: scheduled, lobby, live,
paused, and ended. The candidate never needs a platform account, and the
interviewer controls the room lifecycle.”

If no live interview is seeded, schedule one from an accepted candidate
workspace first. A scheduled room is automatically opened into **LOBBY** when
the recruiter opens its room, so the presenter can use either **Open lobby** or
the room’s automatic lobby transition.

If scheduling returns `409 Conflict`, read the notification. The two expected
cases are:

- **A live interview already exists**: the existing room is located and opened.
- **The application must be accepted first**: ask the candidate to open and
  accept the assessment invitation, then reload the workspace.

If the room cannot connect, verify that the backend and WebSocket endpoint are
running and retry from the room’s **Retry** action. A server-side STOMP error
is displayed directly instead of becoming a 30-second timeout.

### Invitation and email verification

The recruiter can create or resend an invitation from the candidate workspace.
Both actions return a fresh one-time link and dispatch it through the configured
SMTP provider. Resending revokes the previous link, so only the newest link is
valid.

For local delivery, configure `MAIL_ENABLED=true`, `MAIL_FROM`, and a real
SMTP provider in `.env`, then recreate the backend container. The bundled
Mailtrap demo SMTP endpoint only delivers to the Mailtrap account owner; it
will reject other Gmail, school, or demo-domain recipients with
`554 5.7.1 Demo domains can only be used to send emails to account owners`.
That is an SMTP-provider restriction, not an AIA invitation or resend failure.
Use a verified sender with Gmail App Password, Brevo, SendGrid, Mailgun, SES,
or Mailtrap production/custom-domain SMTP to deliver to arbitrary inboxes.

The current fresh dataset includes these candidate actors in the
**Senior Backend Engineer** job:

| Candidate | Email | Access |
|---|---|---|
| Yahya Yahya | `yahiahwewi@gmail.com` | Invitation token, no password |
| Yahya Houaoui | `yahya.houaoui@esprit.tn` | Invitation token, no password |
| Wael Ghribi | `waelghribi49@gmail.com` | Invitation token, no password |
| Amine Ben Salem | `amine.bensalem@example.com` | Invitation token, no password |
| Nour Haddad | `nour.haddad@example.com` | Invitation token, no password |
| Lina Trabelsi | `lina.trabelsi@example.com` | Invitation token, no password |
| Karim Mansour | `karim.mansour@example.com` | Invitation token, no password |
| Sarra Jaziri | `sarra.jaziri@example.com` | Invitation token, no password |

Candidates do not have platform passwords. Their invitation or live-room
token is their credential. The first accepted live-interview demo currently
uses Yahya Yahya and the recruiter opens the room from the application
workspace.

### Full recruiter-to-live-interview UX scenario

Use two browser windows: the authenticated recruiter window and a private
candidate window. This is the deterministic presenter sequence:

1. Sign in at `/auth/login` with the generated recruiter credentials.
2. Open `/recruiter/candidates`.
3. Open the candidate workspace for the selected application.
4. Confirm the application badge is **Accepted**. If it is **Invited**, copy
   or resend the invitation, open it in the candidate window, and click
   **Accept invitation** before continuing.
5. Click **Schedule live interview**. The app creates one scheduled room and
   navigates to `/recruiter/interviews/{interviewId}/live`.
6. If the candidate already has a room, click the same action again. The app
   finds the existing room instead of creating a duplicate.
7. In the recruiter room, verify the candidate name, job, participants, timer,
   chat, notes, code editor, and **SCHEDULED** or **LOBBY** status.
8. Click **Open lobby**, or allow the room page to transition a scheduled room
    automatically to **LOBBY**. The candidate live-room email is attempted at
    this moment.
9. If the email does not arrive, use **Copy / resend candidate link** in the
    recruiter room. The button retries delivery and displays the fresh
    `http://localhost:4200/candidate/live/{token}` URL so it can be pasted into
    email, chat, or the candidate browser. The URL is valid until the interview
    expires; generating a replacement invalidates the previous URL.
10. In the candidate window, open the candidate URL. The candidate sees the
    complete live-room UI and joins without a platform account:
    camera/microphone preview, interviewer video, mute/camera controls,
    participant presence, live chat, and the shared coding workspace.
11. Return to the recruiter room and verify the candidate appears as
    **JOINED** in participants.
12. Click **Start Interview** and verify **LIVE** appears in both windows.
13. Test microphone, camera, chat, collaborative editor, and interviewer
    notes.
14. Click **Pause**, verify **PAUSED**, then click **Resume** and verify
    **LIVE**.
15. Click **End Interview**, confirm, and verify the candidate sees the ended
    state.
16. Return to the application workspace and verify the live-interview event
    is visible in the activity timeline.

### Expected failure checks

| Action | Expected result |
|---|---|
| Schedule an invited application | Disabled guidance or explicit `409`: accept invitation first |
| Schedule an application with an active room | Existing room opens; no duplicate room |
| Open a scheduled room directly | Room enters `LOBBY`, not a WebSocket timeout |
| Join an inactive/completed room | Immediate server error, not a 30-second timeout |
| Resend invitation | Fresh token is returned; old token is revoked |
| SMTP rejects recipient | Backend logs the provider reason; configure a deliverable SMTP provider |
| Live-room email does not arrive | Use **Copy / resend candidate link** in the recruiter room |
| Candidate camera or interviewer video is unavailable | Allow browser camera/microphone access; configure TURN for different networks |

## 7. Decisions and explainability

For Alice, Sara, and Marc:

1. Use **Move…** in the candidate workspace to demonstrate pipeline status
   transitions.
2. Compare the deterministic score, verdict, pending review count, and latest
   decision.
3. Show that decisions are recorded as an auditable history rather than
   silently replacing the previous decision.
4. For Sara, resolve the QROC review before presenting the final decision.
5. For Marc, open the evidence behind the low score instead of describing the
   verdict as a black-box AI result.

Use this sentence: “AI can assist with review, but it does not become the
source of truth for scores, verdicts, or hiring decisions.”

## 8. Integrity and fraud evidence

Open a completed or in-progress application workspace and locate the
**Integrity** card.

Demonstrate:

1. Tab/window switching or other recorded signals, when present in the seeded
   session.
2. Signal severity and timestamp.
3. The review lifecycle: open, dismissed, or confirmed.
4. That integrity evidence is displayed alongside the assessment and does not
   silently modify the deterministic score.

## 9. Analytics

Open `/recruiter/analytics`.

1. Show KPI cards and the hiring funnel.
2. Show score and decision distributions.
3. Show skill aggregation and job performance.
4. Change the date preset.
5. Filter by **Senior Backend Engineer**.
6. Click **Reset** and refresh the data.
7. Open the job’s **Analytics** tab and compare the job-scoped view with the
   organization dashboard.

## 10. Reports and exports

Open `/recruiter/reports`.

1. Select **Senior Backend Engineer** from the job filter.
2. Click **Export CSV** and open the downloaded file.
3. Click **Export PDF** and show the one-page-per-application report.
4. Explain that the export contains the latest score and latest decision,
   while the application workspace remains the canonical detailed evidence
   view.

## 11. Admin and supporting surfaces

If an account with admin permissions is available:

1. Open `/admin`.
2. Demonstrate user and organization administration.
3. Return to the recruiter workspace and confirm that tenant data remains
   scoped to the current organization.

The sidebar also exposes **Skills**, **Templates**, and **Settings**. Use
**Templates** to explain reusable pipeline configuration and **Skills** to
explain the taxonomy used by score aggregation.

## 12. Recommended 12-minute presentation order

| Time | Surface | Outcome |
|---:|---|---|
| 0:00–1:00 | Login + Overview | Establish identity and workspace |
| 1:00–2:30 | Jobs + Pipeline | Explain the hiring model |
| 2:30–4:30 | Candidate workspace | Show score-to-evidence traceability |
| 4:30–7:30 | Live interview | Demonstrate lobby, video, chat, controls, pause, end |
| 7:30–9:00 | Assessment states | Compare HIRE, MAYBE, NO_HIRE, manual review |
| 9:00–10:30 | Analytics | Show organization and job metrics |
| 10:30–11:30 | Reports | Export CSV and PDF |
| 11:30–12:00 | Integrity + closing | Reinforce evidence-first decisions |

## 13. Presenter checklist

- [ ] Docker services are healthy.
- [ ] The runner is healthy if code-assessment evidence is shown.
- [ ] The latest seed-script credentials are available.
- [ ] Camera and microphone permissions are allowed in both browser windows.
- [ ] The candidate live token is copied before starting the live segment.
- [ ] Browser pop-up/download permissions are enabled for CSV/PDF exports.
- [ ] No real candidate data or production credentials are used.
- [ ] The presenter can explain the difference between recruiter login and
  candidate invitation-token access.
