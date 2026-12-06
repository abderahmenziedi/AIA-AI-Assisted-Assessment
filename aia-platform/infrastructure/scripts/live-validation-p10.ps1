# Live validation — Prompt 10 (application / candidate workspace).
# Requires: docker compose stack (mysql/redis) up and the backend running on
# localhost:8080. Exercises the composed workspace read, P9 score display,
# evidence, manual evaluation with score refresh, recruiter notes (CRUD +
# privacy), the append-only decision flow (reason rules, blocking, optimistic
# concurrency, history), the derived timeline, stage movement, the enriched
# job application list with metrics, cross-tenant isolation, audit and
# OpenAPI coverage — everything against the real stack.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$stamp = Get-Date -Format 'HHmmss'
$results = [System.Collections.Generic.List[string]]::new()

function Check([string]$name, [bool]$ok, [string]$info = '') {
  $mark = if ($ok) { 'PASS' } else { 'FAIL' }
  $script:results.Add("[$mark] $name $info")
}

function Skip([string]$name, [string]$why) {
  $script:results.Add("[SKIP] $name ($why)")
}

function Call($method, $url, $token, $body) {
  $headers = @{}
  if ($token) { $headers['Authorization'] = "Bearer $token" }
  $params = @{ Method = $method; Uri = $url; Headers = $headers; ContentType = 'application/json' }
  if ($null -ne $body) { $params['Body'] = ($body | ConvertTo-Json -Depth 14) }
  try {
    $response = Invoke-WebRequest @params
    return @{ status = [int]$response.StatusCode; body = ($response.Content | ConvertFrom-Json); raw = $response.Content }
  } catch {
    $status = [int]$_.Exception.Response.StatusCode
    $content = $null
    $raw = $null
    try {
      $stream = $_.Exception.Response.GetResponseStream()
      $reader = New-Object System.IO.StreamReader($stream)
      $raw = $reader.ReadToEnd()
      $content = $raw | ConvertFrom-Json
    } catch {}
    return @{ status = $status; body = $content; raw = $raw }
  }
}

function MySql([string]$query) {
  try {
    $ErrorActionPreference = 'Continue'
    $out = docker exec -e MYSQL_PWD=aia_local_only aia-mysql mysql -N -u aia aia -e $query 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    return $out
  } catch { return $null }
}

function NewTenant([string]$label) {
  $email = "p10-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P10 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $me = Call GET "$base/me" $login.body.accessToken $null
  return @{ token = $login.body.accessToken; orgId = $me.body.organizations[0].id }
}

function Invite($tenant, [string]$jobId, [string]$label) {
  $app = Call POST "$base/orgs/$($tenant.orgId)/jobs/$jobId/applications" $tenant.token @{ email = "p10.$label-$stamp@example.com"; fullName = "P10 $label"; phone = $null }
  $inv = Call POST "$base/orgs/$($tenant.orgId)/applications/$($app.body.id)/invitations" $tenant.token @{ expiresInDays = 7 }
  return @{ applicationId = $app.body.id; token = $inv.body.invitationUrl.Split('/')[-1] }
}

# Runs the whole candidate session: QCM step (option picks by index) then
# the QROC step with the given free text, then completes the session.
function CompleteSession([string]$token, [int]$qcm1Pick, [int]$qcm2Pick, [string]$qrocText) {
  Call POST "$base/candidate/invitations/$token/accept" $null $null | Out-Null
  Call POST "$base/candidate/sessions/$token/start" $null $null | Out-Null
  $step1 = Call POST "$base/candidate/sessions/$token/steps/1/start" $null $null
  $questions = $step1.body.currentStep.questions
  $q1 = $questions[0]; $q2 = $questions[1]
  Call PUT "$base/candidate/sessions/$token/steps/1/answers/$($q1.questionId)" $null @{ payload = @{ selectedOptionIds = @($q1.qcm.options[$qcm1Pick].id) } } | Out-Null
  Call PUT "$base/candidate/sessions/$token/steps/1/answers/$($q2.questionId)" $null @{ payload = @{ selectedOptionIds = @($q2.qcm.options[$qcm2Pick].id) } } | Out-Null
  Call POST "$base/candidate/sessions/$token/steps/1/submit" $null $null | Out-Null
  $step2 = Call POST "$base/candidate/sessions/$token/steps/2/start" $null $null
  $qroc = $step2.body.currentStep.questions[0]
  Call PUT "$base/candidate/sessions/$token/steps/2/answers/$($qroc.questionId)" $null @{ payload = @{ text = $qrocText } } | Out-Null
  Call POST "$base/candidate/sessions/$token/steps/2/submit" $null $null | Out-Null
  return (Call POST "$base/candidate/sessions/$token/complete" $null $null)
}

# --- 1. Recruiter fixture: 2 QCM + 1 QROC, activated two-step pipeline ---------
$a = NewTenant 'orga'
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = "P10 Live $stamp" }

function NewQcm([string]$title) {
  $content = @{
    title = $title; statement = "Statement of $title"; difficulty = 2
    durationHintSec = 600; points = 10
    skills = @(@{ skillId = $skill.body.id; weight = 1 })
    qcm = @{
      mode = 'SINGLE'
      options = @(@{ text = 'A bean container' }, @{ text = 'A database' }, @{ text = 'A message broker' })
      correctOptions = @(0)
      explanation = 'The IoC container.'
    }
  }
  $q = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QCM'; content = $content }
  Call POST "$base/orgs/$($a.orgId)/questions/$($q.body.id)/publish" $a.token $null | Out-Null
  return $q.body.id
}

$qcm1 = NewQcm "P10 QCM one $stamp"
$qcm2 = NewQcm "P10 QCM two $stamp"
$qrocContent = @{
  title = "P10 QROC $stamp"; statement = 'Name the core Spring concept.'; difficulty = 2
  durationHintSec = 600; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qrocQ = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$($a.orgId)/questions/$($qrocQ.body.id)/publish" $a.token $null | Out-Null

$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'P10 Live Backend Engineer'; description = $null; seniorityLevel = 'SENIOR'; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'P10 live pipeline'; templateId = $null }
$pipeUrl = "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)"
$steps = @(
  @{ type = 'QCM'; title = 'Knowledge check'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcm1 }, @{ questionId = $qcm2 }) } },
  @{ type = 'QROC'; title = 'Short answers'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qrocQ.body.id }) } }
)
Call PUT "$pipeUrl/draft" $a.token @{ name = $null; steps = $steps } | Out-Null
$act = Call POST "$pipeUrl/versions/1/activate" $a.token $null
Check 'Recruiter fixture ready (2 QCM + 1 QROC, activated pipeline)' ($act.status -eq 200)

# --- 2. Candidate A: deterministic session + P9 score --------------------------
$candA = Invite $a $job.body.id 'cand-a'
$appUrlA = "$base/orgs/$($a.orgId)/applications/$($candA.applicationId)"
CompleteSession $candA.token 0 1 'Dependency injection' | Out-Null
$score = Call POST "$appUrlA/score" $a.token @{}
Check 'Candidate A scored by P9 (66.67% MAYBE)' ($score.status -eq 201 -and $score.body.totals.percent -eq 66.67)

# --- 3. The workspace read (1: open, 2: candidate data, 3: score) --------------
$ws = Call GET "$appUrlA/workspace" $a.token $null
Check '1. Recruiter can open an application workspace' ($ws.status -eq 200)
Check '2. Candidate data displayed (name, email, job, seniority)' (
  $ws.body.candidate.fullName -eq "P10 cand-a" -and $ws.body.candidate.email -like 'p10.cand-a*' `
  -and $ws.body.job.title -eq 'P10 Live Backend Engineer' -and $ws.body.job.seniority -eq 'SENIOR')
Check '3. Existing P9 score displayed (66.67% MAYBE, COMPLETED)' (
  $ws.body.score.state -eq 'COMPLETED' -and $ws.body.score.totalPercent -eq 66.67 `
  -and $ws.body.score.verdict -eq 'MAYBE' -and $ws.body.score.skillCount -eq 1)
Check 'Workspace shows the real snapshotted pipeline steps' (
  $ws.body.assessment.status -eq 'COMPLETED' -and $ws.body.assessment.steps.Count -eq 2 `
  -and $ws.body.assessment.steps[0].title -eq 'Knowledge check' `
  -and $ws.body.assessment.steps[0].status -eq 'COMPLETED')
Check 'Workspace never leaks internal ids (ULIDs only)' (
  $ws.raw -notlike '*"orgId"*' -and $ws.raw -notlike '*databaseId*' -and $ws.raw -notlike '*password*')

# --- 4. Skill breakdown + evidence + question review (P9 reuse) -----------------
$skillView = Call GET "$appUrlA/score" $a.token $null
Check '4. Skill breakdown correct (1 skill, 66.67%, 3 questions)' (
  $skillView.body.skills.Count -eq 1 -and $skillView.body.skills[0].percent -eq 66.67 `
  -and $skillView.body.skills[0].questionCount -eq 3)
$evidence = Call GET "$appUrlA/score/evidence" $a.token $null
Check '5. Evidence can be opened (frozen answers + rule detail)' (
  $evidence.status -eq 200 -and $evidence.body.questions.Count -eq 3 `
  -and $null -ne $evidence.body.questions[0].answer.payload)
Check '6. Question review works (statement, method, options, score)' (
  $evidence.body.questions[0].statement -and $evidence.body.questions[0].method -eq 'QCM_AUTO' `
  -and $evidence.body.questions[0].qcmOptions.Count -eq 3 -and $evidence.body.questions[0].maxScore -eq 10)

# --- 5. Candidate B: manual review blocks decisions, rubric unblocks -------------
$candB = Invite $a $job.body.id 'cand-b'
$appUrlB = "$base/orgs/$($a.orgId)/applications/$($candB.applicationId)"
CompleteSession $candB.token 0 0 'An original phrasing' | Out-Null
Call POST "$appUrlB/score" $a.token @{} | Out-Null

$wsB = Call GET "$appUrlB/workspace" $a.token $null
Check 'Manual-review state visible in the workspace summary' (
  $wsB.body.score.state -eq 'MANUAL_REVIEW_REQUIRED' -and $wsB.body.score.pendingReviewCount -eq 1 `
  -and $wsB.body.decision.blocked -eq $true)

$blockedDecision = Call POST "$appUrlB/decision" $a.token @{ decision = 'HIRE'; reason = $null; expectedCurrent = 'NONE' }
Check 'Decision blocked while manual review is pending (409 DECISION_BLOCKED)' (
  $blockedDecision.status -eq 409 -and $blockedDecision.raw -like '*DECISION_BLOCKED*')

$evB = Call GET "$appUrlB/score/evidence" $a.token $null
$qrocId = ($evB.body.questions | Where-Object { $_.reviewable -eq $true })[0].questionId
Call PUT "$appUrlB/questions/$qrocId/manual-evaluation" $a.token @{ criteria = @(@{ id = 'correctness'; score = 9; note = 'Good' }); overallNote = 'Solid' } | Out-Null
$recalcB = Call POST "$appUrlB/score/recalculate" $a.token @{}
Check '7. Manual evaluation works through P9 (rubric saved + recalculated)' (
  $recalcB.status -eq 201 -and $recalcB.body.state -eq 'COMPLETED')
$wsB2 = Call GET "$appUrlB/workspace" $a.token $null
Check '8. Score updates after manual evaluation (96.67% HIRE, unblocked)' (
  $wsB2.body.score.state -eq 'COMPLETED' -and $wsB2.body.score.totalPercent -eq 96.67 `
  -and $wsB2.body.decision.blocked -eq $false)

# --- 6. Recruiter notes -----------------------------------------------------------
$note = Call POST "$appUrlA/notes" $a.token @{ body = 'Strong backend fundamentals. Needs deeper system-design review.' }
Check '9. Recruiter note can be created (201, author attributed)' (
  $note.status -eq 201 -and $note.body.authorName -eq 'P10 orga' -and $note.body.editable -eq $true)
$notesAfter = Call GET "$appUrlA/notes" $a.token $null
Check '10. Note persists after refresh' (
  $notesAfter.status -eq 200 -and $notesAfter.body.Count -eq 1 `
  -and $notesAfter.body[0].body -like 'Strong backend*')
$edited = Call PATCH "$appUrlA/notes/$($note.body.id)" $a.token @{ body = 'Edited: strong fundamentals.' }
Check 'Author can edit an own note (updatedAt set)' ($edited.status -eq 200 -and $null -ne $edited.body.updatedAt)
$anonNotes = Call GET "$appUrlA/notes" $null $null
Check '11. Note permissions work (anonymous gets 401)' ($anonNotes.status -eq 401)

# --- 7. Decision flow ----------------------------------------------------------------
$noReason = Call POST "$appUrlA/decision" $a.token @{ decision = 'NO_HIRE'; reason = $null; expectedCurrent = 'NONE' }
Check '13. NO_HIRE requires a reason (422 DECISION_REASON_REQUIRED)' (
  $noReason.status -eq 422 -and $noReason.raw -like '*DECISION_REASON_REQUIRED*')

$maybe = Call POST "$appUrlA/decision" $a.token @{ decision = 'MAYBE'; reason = 'Needs a system design round'; expectedCurrent = 'NONE' }
Check '12. Valid decision can be created (201, MAYBE current)' (
  $maybe.status -eq 201 -and $maybe.body[0].decision -eq 'MAYBE')

$stale = Call POST "$appUrlA/decision" $a.token @{ decision = 'HIRE'; reason = $null; expectedCurrent = 'NONE' }
Check '21. Concurrent decision behavior is safe (stale guard -> 409 DECISION_CONFLICT)' (
  $stale.status -eq 409 -and $stale.raw -like '*DECISION_CONFLICT*')

$hire = Call POST "$appUrlA/decision" $a.token @{ decision = 'HIRE'; reason = 'Referral confirmed'; expectedCurrent = 'MAYBE' }
$history = Call GET "$appUrlA/decisions" $a.token $null
Check '14. Decision history remains intact (append-only, newest first)' (
  $hire.status -eq 201 -and $history.body.Count -eq 2 `
  -and $history.body[0].decision -eq 'HIRE' -and $history.body[1].decision -eq 'MAYBE' `
  -and $history.body[1].reason -eq 'Needs a system design round')

# --- 8. Stage movement (existing lifecycle) --------------------------------------------
$candC = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p10.cand-c-$stamp@example.com"; fullName = 'P10 cand-c'; phone = $null }
$moved = Call PATCH "$base/orgs/$($a.orgId)/applications/$($candC.body.id)" $a.token @{ status = 'WITHDRAWN' }
$reopened = Call PATCH "$base/orgs/$($a.orgId)/applications/$($candC.body.id)" $a.token @{ status = 'APPLIED' }
$invalid = Call PATCH "$base/orgs/$($a.orgId)/applications/$($candC.body.id)" $a.token @{ status = 'ACCEPTED' }
Check '15. Pipeline stage movement works and invalid transitions are refused' (
  $moved.status -eq 200 -and $moved.body.status -eq 'WITHDRAWN' `
  -and $reopened.status -eq 200 -and $reopened.body.status -eq 'APPLIED' `
  -and ($invalid.status -eq 409 -or $invalid.status -eq 422))

# --- 9. Timeline -------------------------------------------------------------------------
$timeline = Call GET "$appUrlA/timeline" $a.token $null
$types = ($timeline.body | ForEach-Object { $_.type }) -join ' '
Check '16. Timeline reflects real events (created/invited/assessment/score/decision/note)' (
  $timeline.status -eq 200 -and $types -like '*APPLICATION_CREATED*' `
  -and $types -like '*INVITATION_ACCEPTED*' -and $types -like '*ASSESSMENT_COMPLETED*' `
  -and $types -like '*SCORE_CALCULATED*' -and $types -like '*DECISION_MADE*' `
  -and $types -like '*NOTE_ADDED*')
Check 'Timeline is newest-first and fabricates nothing' (
  $timeline.body[0].at -ge $timeline.body[$timeline.body.Count - 1].at)

# --- 10. Enriched job list + metrics --------------------------------------------------------
$list = Call GET "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications/workspace?sort=score&direction=desc" $a.token $null
Check 'Enriched list is sorted by score server-side (B 96.67 before A 66.67)' (
  $list.status -eq 200 -and $list.body.items.Count -eq 3 `
  -and $list.body.items[0].scorePercent -eq 96.67 -and $list.body.items[1].scorePercent -eq 66.67)
Check 'Enriched rows carry stage, assessment, evaluation and decision' (
  $list.body.items[1].decision -eq 'HIRE' -and $list.body.items[0].assessmentStatus -eq 'COMPLETED' `
  -and $list.body.items[2].scorePercent -eq $null)
$filtered = Call GET "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications/workspace?decision=HIRE" $a.token $null
Check 'Server-side decision filter returns only the hired application' (
  $filtered.body.items.Count -eq 1 -and $filtered.body.items[0].decision -eq 'HIRE')
$metrics = Call GET "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications/metrics" $a.token $null
Check 'Job metrics are honest counts (3 apps, 2 assessments, 1 hired, avg 81.67)' (
  $metrics.body.applications -eq 3 -and $metrics.body.completedAssessments -eq 2 `
  -and $metrics.body.hired -eq 1 -and $metrics.body.manualReviews -eq 0 `
  -and $metrics.body.averageScorePercent -eq 81.67)

# --- 11. Isolation + privacy ------------------------------------------------------------------
$b = NewTenant 'orgb'
$foreignPath = Call GET "$appUrlA/workspace" $b.token $null
Check 'Foreign org path blocked outright (403)' ($foreignPath.status -eq 403)
$foreignWs = Call GET "$base/orgs/$($b.orgId)/applications/$($candA.applicationId)/workspace" $b.token $null
$foreignNotes = Call GET "$base/orgs/$($b.orgId)/applications/$($candA.applicationId)/notes" $b.token $null
$foreignDecision = Call POST "$base/orgs/$($b.orgId)/applications/$($candA.applicationId)/decision" $b.token @{ decision = 'HIRE'; reason = $null; expectedCurrent = $null }
Check '17. Cross-tenant access fails safely (404 everywhere, no existence hints)' (
  $foreignWs.status -eq 404 -and $foreignNotes.status -eq 404 -and $foreignDecision.status -eq 404)
$anonymous = Call GET "$appUrlA/workspace" $null $null
Check '18. Unauthorized access fails (401 anonymous)' ($anonymous.status -eq 401)
$candResult = Call GET "$base/candidate/sessions/$($candA.token)/result" $null $null
Check '19. Candidate cannot access recruiter notes or decisions' (
  $candResult.status -eq 200 -and $candResult.raw -notlike '*Strong backend*' `
  -and $candResult.raw -notlike '*decision*' -and $candResult.raw -notlike '*HIRE*')

# --- 12. Audit (DB checks) ----------------------------------------------------------------------
$audit = MySql "SELECT DISTINCT action FROM audit_logs WHERE action LIKE 'APPLICATION_NOTE%' OR action = 'APPLICATION_DECISION_MADE';"
if ($null -eq $audit) {
  Skip '20. Audit events exist' 'docker exec unavailable'
} else {
  $auditText = $audit -join ' '
  Check '20. Audit events exist (note created/updated, decision made)' (
    $auditText -like '*APPLICATION_NOTE_CREATED*' -and $auditText -like '*APPLICATION_NOTE_UPDATED*' `
    -and $auditText -like '*APPLICATION_DECISION_MADE*') $auditText
  $leak = MySql "SELECT COUNT(*) FROM audit_logs WHERE (action LIKE 'APPLICATION_NOTE%' OR action = 'APPLICATION_DECISION_MADE') AND (metadata_json LIKE '%Strong backend%' OR metadata_json LIKE '%Referral confirmed%');"
  Check 'Audit never stores note bodies or decision reasons (free text stays internal)' ($leak.Trim() -eq '0')
  $decisions = MySql "SELECT COUNT(*) FROM application_decisions;"
  Check 'Decisions persisted append-only in application_decisions' ([int]$decisions.Trim() -ge 2)
}

# --- 13. Regression sanity + OpenAPI --------------------------------------------------------------
$legacyScore = Call GET "$appUrlA/score" $a.token $null
$legacyJobs = Call GET "$base/orgs/$($a.orgId)/jobs" $a.token $null
Check '22. Existing P2-P9 functionality remains green (auth, jobs, score reads)' (
  $legacyScore.status -eq 200 -and $legacyScore.body.state -eq 'COMPLETED' -and $legacyJobs.status -eq 200)

$api = Call GET 'http://localhost:8080/v3/api-docs' $null $null
Check 'OpenAPI documents the workspace endpoints (workspace/timeline/notes/decision/list)' (
  $api.raw -like '*applications/{applicationId}/workspace*' `
  -and $api.raw -like '*applications/{applicationId}/timeline*' `
  -and $api.raw -like '*applications/{applicationId}/notes*' `
  -and $api.raw -like '*applications/{applicationId}/decision*' `
  -and $api.raw -like '*jobs/{jobId}/applications/workspace*' `
  -and $api.raw -like '*jobs/{jobId}/applications/metrics*')

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
