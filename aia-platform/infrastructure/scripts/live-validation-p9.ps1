# Live validation — Prompt 09 (deterministic scoring & evaluation engine).
# Requires: docker compose stack (mysql/redis) up and the backend running on
# localhost:8080. Exercises QCM/QROC auto-scoring, skill aggregation, totals,
# verdicts, evidence, manual rubric review, recalculation immutability,
# determinism, config versions, penalties, override, candidate safety,
# cross-tenant isolation and audit.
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
  $email = "p9-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P9 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $me = Call GET "$base/me" $login.body.accessToken $null
  return @{ token = $login.body.accessToken; orgId = $me.body.organizations[0].id }
}

# Invites one candidate on the job and returns the invitation token.
function Invite($tenant, [string]$jobId, [string]$label) {
  $app = Call POST "$base/orgs/$($tenant.orgId)/jobs/$jobId/applications" $tenant.token @{ email = "p9.$label-$stamp@example.com"; fullName = "P9 $label"; phone = $null }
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
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = "P9 Live $stamp" }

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

$qcm1 = NewQcm "P9 QCM one $stamp"
$qcm2 = NewQcm "P9 QCM two $stamp"
$qrocContent = @{
  title = "P9 QROC $stamp"; statement = 'Name the core Spring concept.'; difficulty = 2
  durationHintSec = 600; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI', 'inversion of control'); caseSensitive = $false }
}
$qrocQ = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$($a.orgId)/questions/$($qrocQ.body.id)/publish" $a.token $null | Out-Null

$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'P9 Live Backend Engineer'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'P9 live pipeline'; templateId = $null }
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

# --- 2. Candidate A: fully deterministic session --------------------------------
$candA = Invite $a $job.body.id 'cand-a'
$scoreUrlA = "$base/orgs/$($a.orgId)/applications/$($candA.applicationId)/score"

# Before completion the candidate result is PENDING and evidence not frozen.
Call POST "$base/candidate/invitations/$($candA.token)/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$($candA.token)/start" $null $null | Out-Null
$notScorable = Call POST $scoreUrlA $a.token @{}
Check 'Live session refuses calculation (409 SESSION_NOT_SCORABLE)' ($notScorable.status -eq 409 -and $notScorable.raw -like '*SESSION_NOT_SCORABLE*')
$pending = Call GET "$base/candidate/sessions/$($candA.token)/result" $null $null
Check 'Candidate result is PENDING before any calculation' ($pending.status -eq 200 -and $pending.body.status -eq 'PENDING')

# Complete: QCM1 correct (option 0), QCM2 wrong (option 1), QROC exact match.
$step1 = Call POST "$base/candidate/sessions/$($candA.token)/steps/1/start" $null $null
$q1 = $step1.body.currentStep.questions[0]; $q2 = $step1.body.currentStep.questions[1]
Call PUT "$base/candidate/sessions/$($candA.token)/steps/1/answers/$($q1.questionId)" $null @{ payload = @{ selectedOptionIds = @($q1.qcm.options[0].id) } } | Out-Null
Call PUT "$base/candidate/sessions/$($candA.token)/steps/1/answers/$($q2.questionId)" $null @{ payload = @{ selectedOptionIds = @($q2.qcm.options[1].id) } } | Out-Null
Call POST "$base/candidate/sessions/$($candA.token)/steps/1/submit" $null $null | Out-Null
$step2 = Call POST "$base/candidate/sessions/$($candA.token)/steps/2/start" $null $null
$qrocRt = $step2.body.currentStep.questions[0]
Call PUT "$base/candidate/sessions/$($candA.token)/steps/2/answers/$($qrocRt.questionId)" $null @{ payload = @{ text = 'Dependency injection' } } | Out-Null
Call POST "$base/candidate/sessions/$($candA.token)/steps/2/submit" $null $null | Out-Null
$done = Call POST "$base/candidate/sessions/$($candA.token)/complete" $null $null
Check 'Candidate A completed the session' ($done.status -eq 200)

$empty = Call GET $scoreUrlA $a.token $null
Check 'Score state is NOT_STARTED before the first calculation' ($empty.status -eq 200 -and $empty.body.state -eq 'NOT_STARTED')

# --- 3. Calculation: QCM auto, QROC auto, skills, totals, verdict ----------------
$score = Call POST $scoreUrlA $a.token @{}
Check 'First calculation succeeds (201 COMPLETED)' ($score.status -eq 201 -and $score.body.state -eq 'COMPLETED')
Check 'Total = 66.67% (100 + 0 + 100 over 30 pts), verdict MAYBE' (
  $score.body.totals.percent -eq 66.67 -and $score.body.totals.raw -eq 20 `
  -and $score.body.totals.max -eq 30 -and $score.body.verdict -eq 'MAYBE')
Check 'One skill aggregates 3 questions at 66.67%' (
  $score.body.skills.Count -eq 1 -and $score.body.skills[0].percent -eq 66.67 `
  -and $score.body.skills[0].questionCount -eq 3)
$q = $score.body.questions
Check 'Per-question scores: QCM_AUTO 100/0 and QROC_AUTO 100' (
  $q.Count -eq 3 -and $q[0].method -eq 'QCM_AUTO' -and $q[0].percent -eq 100 `
  -and $q[1].percent -eq 0 -and $q[2].method -eq 'QROC_AUTO' -and $q[2].percent -eq 100)
Check 'Default thresholds pinned in the snapshot (hire 80 / maybe 60)' (
  $score.body.thresholds.hire -eq 80 -and $score.body.thresholds.maybe -eq 60)

$again = Call POST $scoreUrlA $a.token @{}
Check 'Second first-calculation refused (409 SCORE_ALREADY_EXISTS)' ($again.status -eq 409 -and $again.raw -like '*SCORE_ALREADY_EXISTS*')

# --- 4. Evidence drill-down -------------------------------------------------------
$evidence = Call GET "$scoreUrlA/evidence" $a.token $null
$qcmEv = $evidence.body.questions[0]
Check 'Evidence explains every question (frozen answer + rule detail)' (
  $evidence.body.questions.Count -eq 3 -and $qcmEv.detail.mode -eq 'SINGLE' `
  -and $null -ne $qcmEv.answer.payload.selectedOptionIds -and $qcmEv.items[0].type -eq 'ANSWER')
Check 'Evidence carries QCM option labels for readable display' ($qcmEv.qcmOptions.Count -eq 3)

# --- 5. Determinism + immutable history --------------------------------------------
$recalc = Call POST "$scoreUrlA/recalculate" $a.token @{}
Check 'Recalculation is deterministic (identical 66.67% / MAYBE)' (
  $recalc.status -eq 201 -and $recalc.body.totals.percent -eq 66.67 -and $recalc.body.verdict -eq 'MAYBE')
Check 'Recalculation creates a NEW immutable result (history keeps both)' (
  $recalc.body.resultId -ne $score.body.resultId -and $recalc.body.history.Count -eq 2 `
  -and $recalc.body.history[1].resultId -eq $score.body.resultId `
  -and $recalc.body.history[1].totalPercent -eq 66.67)

# --- 6. Candidate-safe result --------------------------------------------------------
$candResult = Call GET "$base/candidate/sessions/$($candA.token)/result" $null $null
Check 'Candidate sees aggregate percentages once evaluation is complete' (
  $candResult.status -eq 200 -and $candResult.body.status -eq 'AVAILABLE' `
  -and $candResult.body.overallPercent -eq 66.67 -and $candResult.body.skills.Count -eq 1)
Check 'Candidate response never leaks verdicts, thresholds or answer keys' (
  $candResult.raw -notlike '*verdict*' -and $candResult.raw -notlike '*MAYBE*' `
  -and $candResult.raw -notlike '*thresholds*' -and $candResult.raw -notlike '*correctOption*' `
  -and $candResult.raw -notlike '*expectedAnswer*')

# --- 7. Candidate B: manual review + rubric ------------------------------------------
$candB = Invite $a $job.body.id 'cand-b'
$scoreUrlB = "$base/orgs/$($a.orgId)/applications/$($candB.applicationId)/score"
CompleteSession $candB.token 0 0 'An original phrasing of the concept' | Out-Null

$partial = Call POST $scoreUrlB $a.token @{}
Check 'Unmatched QROC yields MANUAL_REVIEW_REQUIRED (never a fake zero)' (
  $partial.status -eq 201 -and $partial.body.state -eq 'MANUAL_REVIEW_REQUIRED' `
  -and $partial.body.verdict -eq 'MANUAL_REVIEW' -and $partial.body.totals.evaluatedPercent -eq 66.67 `
  -and $null -eq $partial.body.questions[2].percent)

$evB = Call GET "$scoreUrlB/evidence" $a.token $null
Check 'Evidence offers the rubric for the reviewable question' (
  $evB.body.questions[2].reviewable -eq $true -and $evB.body.questions[2].rubric[0].id -eq 'correctness')

$qrocId = $evB.body.questions[2].questionId
$badRubric = Call PUT "$base/orgs/$($a.orgId)/applications/$($candB.applicationId)/questions/$qrocId/manual-evaluation" $a.token @{ criteria = @(@{ id = 'unknown'; score = 3 }) }
Check 'Invalid rubric submission rejected (422 RUBRIC_INVALID)' ($badRubric.status -eq 422 -and $badRubric.raw -like '*RUBRIC_INVALID*')

$saved = Call PUT "$base/orgs/$($a.orgId)/applications/$($candB.applicationId)/questions/$qrocId/manual-evaluation" $a.token @{ criteria = @(@{ id = 'correctness'; score = 8; note = 'Good but incomplete' }); overallNote = 'Solid understanding' }
Check 'Manual rubric saved (8/10 = 80%)' ($saved.status -eq 200 -and $saved.body.percent -eq 80)

$completeB = Call POST "$scoreUrlB/recalculate" $a.token @{}
Check 'Rubric completes the score on recalculation (93.33% HIRE)' (
  $completeB.status -eq 201 -and $completeB.body.state -eq 'COMPLETED' `
  -and $completeB.body.totals.percent -eq 93.33 -and $completeB.body.verdict -eq 'HIRE' `
  -and $completeB.body.questions[2].method -eq 'RUBRIC_MANUAL')

# --- 8. Versioned configuration + thresholds -------------------------------------------
$configUrl = "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/scoring-config"
$defaults = Call GET $configUrl $a.token $null
Check 'Effective config defaults to version 0 (hire 80 / maybe 60)' (
  $defaults.body.versionNo -eq 0 -and $defaults.body.thresholds.hire -eq 80)

$badConfig = Call PUT $configUrl $a.token @{ thresholds = @{ hire = 40; maybe = 60 } }
Check 'Invalid thresholds rejected (422 SCORING_CONFIG_INVALID)' ($badConfig.status -eq 422 -and $badConfig.raw -like '*SCORING_CONFIG_INVALID*')

$v1 = Call PUT $configUrl $a.token @{ thresholds = @{ hire = 50; maybe = 30 } }
Check 'Valid update creates configuration version 1' ($v1.status -eq 200 -and $v1.body.versionNo -eq 1)

$reScored = Call POST "$scoreUrlA/recalculate" $a.token @{}
Check 'Recalculation pins config v1: 66.67% is now HIRE' (
  $reScored.body.scoringConfigVersion -eq 1 -and $reScored.body.verdict -eq 'HIRE' `
  -and $reScored.body.thresholds.hire -eq 50)
Check 'Old results keep their own snapshot (history intact)' (
  $reScored.body.history.Count -eq 3 -and $reScored.body.history[2].verdict -eq 'MAYBE')

# --- 9. Explicit penalties ------------------------------------------------------------
$badPenalty = Call POST "$scoreUrlA/recalculate" $a.token @{ penalties = @(@{ points = 20 }) }
Check 'Penalty without a reason refused (422)' ($badPenalty.status -eq 422)

$penalized = Call POST "$scoreUrlA/recalculate" $a.token @{ penalties = @(@{ reason = 'Invalid second submission'; points = 20 }) }
Check 'Attributed penalty applies: 66.67 - 20 = 46.67 -> MAYBE under v1' (
  $penalized.status -eq 201 -and $penalized.body.totals.percent -eq 46.67 `
  -and $penalized.body.verdict -eq 'MAYBE' `
  -and $penalized.body.penalties[0].reason -eq 'Invalid second submission' `
  -and $penalized.body.penalties[0].actorName)

# --- 10. Verdict override ---------------------------------------------------------------
$noReason = Call POST "$scoreUrlA/override" $a.token @{ verdict = 'HIRE' }
Check 'Override without a reason refused (422)' ($noReason.status -eq 422)

$overridden = Call POST "$scoreUrlA/override" $a.token @{ verdict = 'HIRE'; reason = 'Strong referral and portfolio' }
Check 'Override recorded with the original verdict preserved' (
  $overridden.status -eq 201 -and $overridden.body.override.verdict -eq 'HIRE' `
  -and $overridden.body.override.originalVerdict -eq 'MAYBE' `
  -and $overridden.body.override.reason -eq 'Strong referral and portfolio')

$secondOverride = Call POST "$scoreUrlA/override" $a.token @{ verdict = 'NO_HIRE'; reason = 'Changed my mind' }
Check 'A second override is refused (409 OVERRIDE_ALREADY_EXISTS)' ($secondOverride.status -eq 409 -and $secondOverride.raw -like '*OVERRIDE_ALREADY_EXISTS*')

# --- 11. Isolation: anonymous + cross-tenant ---------------------------------------------
$anonymous = Call GET $scoreUrlA $null $null
Check 'Anonymous score access rejected (401)' ($anonymous.status -eq 401)

$b = NewTenant 'orgb'
$foreignPath = Call GET $scoreUrlA $b.token $null
Check 'Foreign org path blocked outright (403)' ($foreignPath.status -eq 403)
$foreignApp = Call GET "$base/orgs/$($b.orgId)/applications/$($candA.applicationId)/score" $b.token $null
Check 'Victim application invisible inside the attacker org (404)' ($foreignApp.status -eq 404)

# --- 12. Persistence + audit (DB checks) ---------------------------------------------------
$rows = MySql "SELECT COUNT(*) FROM score_results;"
if ($null -eq $rows) {
  Skip 'score_results persisted' 'docker exec unavailable'
} else {
  Check 'Immutable score results persisted (one row per calculation)' ([int]$rows.Trim() -ge 6)
  $audit = MySql "SELECT DISTINCT action FROM audit_logs WHERE action LIKE 'SCORE%' OR action LIKE 'MANUAL%' OR action LIKE 'SCORING%';"
  $auditText = $audit -join ' '
  Check 'Scoring lifecycle audited (calculated/recalculated/rubric/override/config)' (
    $auditText -like '*SCORE_CALCULATED*' -and $auditText -like '*SCORE_RECALCULATED*' `
    -and $auditText -like '*MANUAL_RUBRIC_SCORED*' -and $auditText -like '*MANUAL_SCORE_OVERRIDE*' `
    -and $auditText -like '*SCORING_CONFIG_UPDATED*') $auditText
  $leak = MySql "SELECT COUNT(*) FROM audit_logs WHERE action LIKE 'SCORE%' AND (metadata_json LIKE '%selectedOptionIds%' OR metadata_json LIKE '%Dependency injection%');"
  Check 'Audit never stores candidate answers' ($leak.Trim() -eq '0')
}

# --- 13. OpenAPI documents the scoring endpoints ---------------------------------------------
$api = Call GET 'http://localhost:8080/v3/api-docs' $null $null
Check 'OpenAPI documents the scoring endpoints' (
  $api.raw -like '*"/api/v1/orgs/{orgId}/applications/{applicationId}/score"*' `
  -and $api.raw -like '*score/recalculate*' -and $api.raw -like '*manual-evaluation*' `
  -and $api.raw -like '*scoring-config*' -and $api.raw -like '*{token}/result*')

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
