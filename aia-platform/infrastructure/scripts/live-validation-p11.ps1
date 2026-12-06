# Live validation — Prompt 11 (recruiter dashboard & analytics).
# Requires: docker compose stack (mysql/redis) up and the backend running on
# localhost:8080. Builds a deterministic fixture (3 applications, 2 completed
# deterministic sessions, 1 manual-review pending, an appended decision
# history) and validates every documented analytics formula against it:
# overview KPIs, cohort funnel + real pipeline steps, score distribution with
# latest-score-only counting, decision distribution with history that never
# inflates, skill aggregation, manual-review counts, empty periods, date/job
# filters, tenant isolation, RBAC and OpenAPI coverage — plus a P2–P10
# regression sanity pass.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$stamp = Get-Date -Format 'HHmmss'
$results = [System.Collections.Generic.List[string]]::new()

function Check([string]$name, [bool]$ok, [string]$info = '') {
  $mark = if ($ok) { 'PASS' } else { 'FAIL' }
  $script:results.Add("[$mark] $name $info")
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

function NewTenant([string]$label) {
  $email = "p11-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P11 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $me = Call GET "$base/me" $login.body.accessToken $null
  return @{ token = $login.body.accessToken; orgId = $me.body.organizations[0].id }
}

function Invite($tenant, [string]$jobId, [string]$label) {
  $app = Call POST "$base/orgs/$($tenant.orgId)/jobs/$jobId/applications" $tenant.token @{ email = "p11.$label-$stamp@example.com"; fullName = "P11 $label"; phone = $null }
  $inv = Call POST "$base/orgs/$($tenant.orgId)/applications/$($app.body.id)/invitations" $tenant.token @{ expiresInDays = 7 }
  return @{ applicationId = $app.body.id; token = $inv.body.invitationUrl.Split('/')[-1] }
}

# Deterministic candidate run: QCM step (2 questions, option picks by index)
# then the QROC step with the given free text, then session completion.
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
  Call POST "$base/candidate/sessions/$token/complete" $null $null | Out-Null
}

# --- 1. Fixture: tenant A, one activated 2-step pipeline, 3 applications --------
$a = NewTenant 'orga'
$anaUrl = "$base/orgs/$($a.orgId)/analytics"
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = "P11 Live $stamp" }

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

$qcm1 = NewQcm "P11 QCM one $stamp"
$qcm2 = NewQcm "P11 QCM two $stamp"
$qrocContent = @{
  title = "P11 QROC $stamp"; statement = 'Name the core Spring concept.'; difficulty = 2
  durationHintSec = 600; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qrocQ = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$($a.orgId)/questions/$($qrocQ.body.id)/publish" $a.token $null | Out-Null

$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'P11 Live Backend Engineer'; description = $null; seniorityLevel = 'SENIOR'; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'P11 live pipeline'; templateId = $null }
$pipeUrl = "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)"
$steps = @(
  @{ type = 'QCM'; title = 'Knowledge check'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcm1 }, @{ questionId = $qcm2 }) } },
  @{ type = 'QROC'; title = 'Short answers'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qrocQ.body.id }) } }
)
Call PUT "$pipeUrl/draft" $a.token @{ name = $null; steps = $steps } | Out-Null
$act = Call POST "$pipeUrl/versions/1/activate" $a.token $null
Check 'Fixture ready (2 QCM + 1 QROC, activated pipeline)' ($act.status -eq 200)

# cand-a: deterministic 66.67% COMPLETED score, MAYBE -> HIRE decision history,
# then a recalculation (second score_result row for the same application).
$candA = Invite $a $job.body.id 'cand-a'
$appUrlA = "$base/orgs/$($a.orgId)/applications/$($candA.applicationId)"
CompleteSession $candA.token 0 1 'Dependency injection'
$scoreA = Call POST "$appUrlA/score" $a.token @{}
Call POST "$appUrlA/decision" $a.token @{ decision = 'MAYBE'; reason = 'Needs another round'; expectedCurrent = 'NONE' } | Out-Null
Call POST "$appUrlA/decision" $a.token @{ decision = 'HIRE'; reason = 'Round went well'; expectedCurrent = 'MAYBE' } | Out-Null
$recalcA = Call POST "$appUrlA/score/recalculate" $a.token @{}

# cand-b: completed session whose QROC needs review -> MANUAL_REVIEW_REQUIRED.
$candB = Invite $a $job.body.id 'cand-b'
CompleteSession $candB.token 0 0 'An original phrasing'
$scoreB = Call POST "$base/orgs/$($a.orgId)/applications/$($candB.applicationId)/score" $a.token @{}

# cand-c: application only — no invitation, no session.
Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p11.cand-c-$stamp@example.com"; fullName = 'P11 cand-c'; phone = $null } | Out-Null

Check 'Deterministic P9 scores in place (66.67 COMPLETED / recalc / review pending)' (
  $scoreA.body.totals.percent -eq 66.67 -and $recalcA.status -eq 201 `
  -and $scoreB.body.state -eq 'MANUAL_REVIEW_REQUIRED')

# --- 2. Overview: dashboard loads with the documented cohort formulas ------------
$ov = Call GET "$anaUrl/overview" $a.token $null
Check '1. Dashboard overview loads (200, default last 30 days)' ($ov.status -eq 200 -and $null -ne $ov.body.period.from)
Check '2. Correct organization metrics (3 apps, 2 invited/started/completed, 1 decided)' (
  $ov.body.applications -eq 3 -and $ov.body.invited -eq 2 -and $ov.body.started -eq 2 `
  -and $ov.body.completed -eq 2 -and $ov.body.expired -eq 0 -and $ov.body.evaluated -eq 2 `
  -and $ov.body.decided -eq 1 -and $ov.body.hasAnyData -eq $true)
Check '6. Completion rate is correct (completed/started = 100.00)' ($ov.body.completionRate -eq 100.00)
Check '7. Average score is correct (latest COMPLETED per application = 66.67)' ($ov.body.averageScore -eq 66.67)
Check '12. Manual review count is correct (1 latest result awaiting review)' ($ov.body.manualReviewPending -eq 1)
Check 'Completion time computed from persisted timestamps (2 sessions, avg/median/p90 set)' (
  $ov.body.completionTime.completedCount -eq 2 -and $null -ne $ov.body.completionTime.averageSeconds `
  -and $null -ne $ov.body.completionTime.medianSeconds -and $null -ne $ov.body.completionTime.p90Seconds)

# --- 3. Date filter: an old empty window keeps its zeros honest -------------------
$empty = Call GET "$anaUrl/overview?from=2020-01-01&to=2020-01-31" $a.token $null
Check '3. Date filter works (2020 window: empty cohort, no fabricated average)' (
  $empty.status -eq 200 -and $empty.body.applications -eq 0 `
  -and $null -eq $empty.body.averageScore -and $null -eq $empty.body.completionRate `
  -and $empty.body.hasAnyData -eq $true)
Check '13. Empty period behaves correctly (rates null, never 0-of-nothing)' (
  $null -eq $empty.body.decisionRate -and $empty.body.completionTime.completedCount -eq 0)
$invalid = Call GET "$anaUrl/overview?from=2026-09-01&to=2026-08-01" $a.token $null
Check 'Invalid period is rejected (422 VALIDATION_ERROR)' (
  $invalid.status -eq 422 -and $invalid.raw -like '*VALIDATION_ERROR*')

# --- 4. Job filter -----------------------------------------------------------------
$job2 = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'P11 Quiet Job'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$ovJob = Call GET "$anaUrl/overview?jobId=$($job.body.id)" $a.token $null
$ovQuiet = Call GET "$anaUrl/overview?jobId=$($job2.body.id)" $a.token $null
Check '4. Job filter works (job cohort = org cohort here, quiet job = empty)' (
  $ovJob.body.applications -eq 3 -and $ovJob.body.completed -eq 2 `
  -and $ovQuiet.body.applications -eq 0 -and $null -eq $ovQuiet.body.averageScore)

# --- 5. Funnel -----------------------------------------------------------------------
$funnel = Call GET "$anaUrl/funnel" $a.token $null
$stages = $funnel.body.stages
Check '5. Funnel numbers are correct (3 > 2 = 2 = 2 = 2 > 1)' (
  $stages.Count -eq 6 -and $stages[0].count -eq 3 -and $stages[1].count -eq 2 `
  -and $stages[2].count -eq 2 -and $stages[3].count -eq 2 -and $stages[4].count -eq 2 `
  -and $stages[5].count -eq 1)
Check 'Funnel conversions use the previous stage as denominator (66.67 then 100s then 50)' (
  $null -eq $stages[0].conversionPercent -and $stages[1].conversionPercent -eq 66.67 `
  -and $stages[2].conversionPercent -eq 100.00 -and $stages[5].conversionPercent -eq 50.00)
$jobFunnel = Call GET "$anaUrl/funnel?jobId=$($job.body.id)" $a.token $null
Check 'Job funnel exposes the REAL snapshotted pipeline steps (2 steps, reached=completed=2)' (
  $jobFunnel.body.steps.Count -eq 2 -and $jobFunnel.body.steps[0].title -eq 'Knowledge check' `
  -and $jobFunnel.body.steps[0].reached -eq 2 -and $jobFunnel.body.steps[0].completed -eq 2 `
  -and $jobFunnel.body.steps[1].title -eq 'Short answers')

# --- 6. Scores: latest COMPLETED only, recalcs never double-count --------------------
$scores = Call GET "$anaUrl/scores" $a.token $null
$bucketCounts = ($scores.body.buckets | ForEach-Object { $_.count }) -join ','
Check '8. Latest score only is counted (1 evaluated app despite 2 score rows)' (
  $scores.body.evaluatedApplications -eq 1 -and $scores.body.averageScore -eq 66.67)
Check 'Score distribution buckets are honest (single candidate in 61-80)' (
  $bucketCounts -eq '0,0,0,1,0') "buckets=$bucketCounts"
Check 'Manual-review totals are excluded from score analytics (cand-b absent)' (
  $scores.body.evaluatedApplications -eq 1)

# --- 7. Decisions: history never inflates ----------------------------------------------
$decisions = Call GET "$anaUrl/decisions" $a.token $null
Check '9. Decision distribution is correct (1 HIRE, 0 MAYBE, 0 NO_HIRE)' (
  $decisions.body.decided -eq 1 -and $decisions.body.hire -eq 1 `
  -and $decisions.body.maybe -eq 0 -and $decisions.body.noHire -eq 0)
Check '10. Historical decisions do not inflate counts (MAYBE->HIRE counts once)' (
  $decisions.body.decided -eq 1 -and $decisions.body.hireRate -eq 100.00)
$history = Call GET "$appUrlA/decisions" $a.token $null
Check 'Decision history itself remains append-only (2 rows: HIRE over MAYBE)' (
  $history.body.Count -eq 2 -and $history.body[0].decision -eq 'HIRE' `
  -and $history.body[1].decision -eq 'MAYBE')

# --- 8. Skills ---------------------------------------------------------------------------
$skills = Call GET "$anaUrl/skills" $a.token $null
$skillRow = $skills.body.skills | Where-Object { $_.name -eq "P11 Live $stamp" }
Check '11. Skill aggregation is correct (1 evaluated candidate, 66.67 average)' (
  $null -ne $skillRow -and $skillRow.averagePercent -eq 66.67 -and $skillRow.evaluatedCount -eq 1)

# --- 9. Activity + job performance table ----------------------------------------------------
$activity = Call GET "$anaUrl/activity" $a.token $null
$activityTypes = ($activity.body | ForEach-Object { $_.type }) -join ' '
Check 'Activity feed derives from real records (completions, decisions, invitations, scores)' (
  $activity.status -eq 200 -and $activityTypes -like '*ASSESSMENT_COMPLETED*' `
  -and $activityTypes -like '*DECISION_MADE*' -and $activityTypes -like '*INVITATION_SENT*' `
  -and $activityTypes -like '*SCORE_CALCULATED*')
$jobs = Call GET "$anaUrl/jobs?sort=applications&direction=desc" $a.token $null
$row = $jobs.body | Where-Object { $_.title -eq 'P11 Live Backend Engineer' }
Check '16. Job analytics matches the dashboard job filter (3 apps, 2 completed, 1 hire)' (
  $row.applications -eq 3 -and $row.completed -eq 2 -and $row.completionRate -eq 66.67 `
  -and $row.averageScore -eq 66.67 -and $row.hired -eq 1 -and $row.rejected -eq 0 `
  -and $row.manualReviews -eq 1)
Check 'Quiet job row shows no data instead of zeros-as-facts (null average)' (
  ($jobs.body | Where-Object { $_.title -eq 'P11 Quiet Job' }).averageScore -eq $null)

# --- 10. Security: tenant isolation + RBAC ---------------------------------------------------
$b = NewTenant 'orgb'
$foreignPath = Call GET "$anaUrl/overview" $b.token $null
Check '14. Cross-tenant access is denied (foreign org path -> 403)' ($foreignPath.status -eq 403)
$foreignJob = Call GET "$base/orgs/$($b.orgId)/analytics/overview?jobId=$($job.body.id)" $b.token $null
Check 'Foreign job id inside own org resolves to a plain 404 (no existence hint)' ($foreignJob.status -eq 404)
$anonymous = Call GET "$anaUrl/overview" $null $null
Check '15. Unauthorized access is denied (anonymous -> 401)' ($anonymous.status -eq 401)
$ownEmpty = Call GET "$base/orgs/$($b.orgId)/analytics/overview" $b.token $null
Check 'Fresh organization reports hasAnyData=false (empty-state contract)' (
  $ownEmpty.status -eq 200 -and $ownEmpty.body.hasAnyData -eq $false -and $ownEmpty.body.applications -eq 0)

# --- 11. Regression sanity + OpenAPI -----------------------------------------------------------
$ws = Call GET "$appUrlA/workspace" $a.token $null
$legacyJobs = Call GET "$base/orgs/$($a.orgId)/jobs" $a.token $null
Check '17. Existing P2-P10 functionality remains green (workspace, score, jobs)' (
  $ws.status -eq 200 -and $ws.body.score.totalPercent -eq 66.67 -and $legacyJobs.status -eq 200)

$api = Call GET 'http://localhost:8080/v3/api-docs' $null $null
Check 'OpenAPI documents all analytics endpoints' (
  $api.raw -like '*analytics/overview*' -and $api.raw -like '*analytics/funnel*' `
  -and $api.raw -like '*analytics/scores*' -and $api.raw -like '*analytics/decisions*' `
  -and $api.raw -like '*analytics/skills*' -and $api.raw -like '*analytics/activity*' `
  -and $api.raw -like '*analytics/jobs*')

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
