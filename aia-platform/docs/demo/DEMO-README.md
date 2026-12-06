# AIA Demo Runbook

This is the short presenter guide for the local AIA demo. Start the stack first:

```powershell
docker compose up -d
.\infrastructure\scripts\demo-aia-e2e.ps1
```

Open the application at <http://localhost:4200>. The seed script creates or
reuses the recruiter's demo organization, registers three fixed demo accounts,
and grants the interviewer/admin accounts membership in that organization.

## Demo accounts

| Role | Email | Password | Status |
|---|---|---|---|
| Recruiter | `sarah.martin@demo.aia` | `Demo!23456` | Fixed presenter account |
| Interviewer | `alex.interviewer@demo.aia` | `Demo!23456` | Fixed presenter account with the `INTERVIEWER` role |
| Admin | `olivia.admin@demo.aia` | `Demo!23456` | Fixed presenter account with the `ADMIN` role |

```text
Recruiter: sarah.martin@demo.aia
Interviewer: alex.interviewer@demo.aia
Admin: olivia.admin@demo.aia
```

Candidates do not have platform passwords. They receive one-time invitation
links by email. In local development, inspect MailHog at
<http://localhost:8025>; if an external SMTP provider is configured, use the
candidate link shown by the recruiter room when email delivery is unavailable.

## Core demo scenario

### 1. Prepare the pipeline

**Login as:** the seeded recruiter.  
**Why:** the recruiter owns the organization, job, pipeline, applications, and
live interview.  
**Go to:** `Recruiter > Jobs` and open the seeded job.  
**Do:** review the pipeline steps and published questions, then open
`Recruiter > Candidates` to select an application.

### 2. Invite a candidate

**Login as:** the recruiter.  
**Why:** an invitation creates the candidate's secure assessment session.  
**Go to:** the application workspace for an invited candidate.  
**Do:** choose **Send invitation**, then open MailHog and follow the candidate
link. The token is single-use, expiring, and revocable.

### 3. Complete and review the assessment

**Login as:** the candidate through the invitation link; no password is needed.  
**Why:** the assessment produces the evidence used by the recruiter.  
**Go to:** the candidate runtime opened from the email.  
**Do:** answer the QCM/QROC steps, run the code question, and submit. Return
to the recruiter application workspace to review answers, score, integrity
signals, and the decision history.

### 4. Start a live video interview

**Login as:** the recruiter.  
**Why:** only an accepted application can have a live interview scheduled.  
**Go to:** `Recruiter > Applications > <accepted application>`.  
**Do:**

1. Set the application decision/status to accepted if needed.
2. Select **Schedule live interview** and choose a time.
3. Open the interview from `Recruiter > Interviews`.
4. Select **Open lobby**. This changes the room from `SCHEDULED` to `LOBBY`,
   generates the candidate token, and attempts the live-room email.
5. If the email is not available, select **Copy / resend candidate link** and
   open the copied URL in a second browser window.
6. Keep the recruiter room open and open the candidate URL in the second
   window. Grant camera and microphone permission in both windows.
7. Select **Start interview**. Confirm the recruiter sees the candidate video
   and the candidate sees the interviewer video.
8. Use the **Participants** card to confirm both people are joined. Test mute,
   camera toggle, chat, and the shared **Code** workspace.
9. In the recruiter Code tab, select a language and type in the editor. Edits
   are synchronized to the candidate workspace.
10. Add recruiter notes, pause/resume the interview, then select **End
    interview** and confirm the completion state.

The room lifecycle is:
`SCHEDULED -> LOBBY -> LIVE -> PAUSED/LIVE -> COMPLETED`.

## Candidate live-room checklist

The candidate room should show:

- waiting lobby and interview status;
- interviewer and candidate video panels;
- microphone and camera controls;
- participant names and joined indicators;
- real-time chat;
- shared workspace for the interview exercise;
- timer and paused/completed states.

If video is unavailable, check browser permissions and whether another tab is
already using the camera. Restrictive networks require a TURN server; local
development uses the configured STUN server.

## Secondary features

The same recruiter workspace also includes jobs and templates, question
authoring, analytics, CSV/PDF reports, integrity review, notes and decisions,
notifications, SSO configuration, and organization administration. These are
supporting demo points; the core presentation should focus on the assessment
evidence and the recruiter-to-candidate live interview journey above.

For the extended feature inventory and troubleshooting notes, see
[APP-FEATURES-DEMO.md](./APP-FEATURES-DEMO.md).

## Local services in simple terms

- **runner** — executes candidate code safely in isolated containers and
  returns test results to the assessment.
- **minio-init** — one-time setup helper that creates the MinIO bucket and
  applies the local object-storage configuration.
- **redis** — fast temporary data store used for caching, rate limits, and
  short-lived application state.
- **minio** — S3-compatible object storage for test bundles, uploaded files,
  and generated artifacts such as reports.
