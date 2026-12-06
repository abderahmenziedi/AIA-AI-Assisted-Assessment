# Live validation — Prompt 07 (assessment session engine).
# Runs against the local backend (real MySQL/Redis/RabbitMQ/MinIO).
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

# MySQL access (timer forcing + audit checks). Degrades to SKIP without Docker.
function MySql([string]$query) {
  try {
    $ErrorActionPreference = 'Continue'
    $out = docker exec -e MYSQL_PWD=aia_local_only aia-mysql mysql -N -u aia aia -e $query 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    return $out
  } catch { return $null }
}

function NewTenant([string]$label) {
  $email = "p7-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P7 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $me = Call GET "$base/me" $login.body.accessToken $null
  return @{ token = $login.body.accessToken; orgId = $me.body.organizations[0].id }
}

function NewQuestion($tenant, [string]$type, $content) {
  $q = Call POST "$base/orgs/$($tenant.orgId)/questions" $tenant.token @{ type = $type; content = $content }
  Call POST "$base/orgs/$($tenant.orgId)/questions/$($q.body.id)/publish" $tenant.token $null | Out-Null
  return $q.body.id
}

$a = NewTenant 'orga'
$b = NewTenant 'orgb'

# --- Recruiter side: questions, job, activated pipeline -----------------------
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = "P7 Live $stamp" }
$qcmContent = @{
  title = 'Live QCM v1'; statement = 'What is the Spring IoC container?'; difficulty = 2
  durationHintSec = 300; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qcm = @{ mode = 'SINGLE'
    options = @(@{ text = 'A bean container' }, @{ text = 'A database' }, @{ text = 'A broker' })
    correctOptions = @(0); explanation = 'IoC container manages beans.' }
}
$qcmId = NewQuestion $a 'QCM' $qcmContent
$qrocContent = @{
  title = 'Live QROC v1'; statement = 'Explain dependency injection.'; difficulty = 2
  durationHintSec = 300; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qrocId = NewQuestion $a 'QROC' $qrocContent

$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'Live P7 Platform Engineer'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'Live P7 pipeline'; templateId = $null }
$pipeUrl = "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)"
$steps = @(
  @{ type = 'QCM'; title = 'Knowledge check'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcmId }) } },
  @{ type = 'QROC'; title = 'Short answers'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qrocId }) } }
)
Call PUT "$pipeUrl/draft" $a.token @{ name = $null; steps = $steps } | Out-Null
$act = Call POST "$pipeUrl/versions/1/activate" $a.token $null
Check 'Recruiter fixture ready (questions + activated pipeline)' ($act.status -eq 200)

$app = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p7.candidate-$stamp@example.com"; fullName = 'Livia Candidate'; phone = $null }
$inv = Call POST "$base/orgs/$($a.orgId)/applications/$($app.body.id)/invitations" $a.token @{ expiresInDays = 7 }
$token = $inv.body.invitationUrl.Split('/')[-1]

# --- 1/2/3. Acceptance creates exactly one pinned session ---------------------
$preState = Call GET "$base/candidate/sessions/$token" $null $null
Check 'Session runtime refuses unaccepted invitations (409)' ($preState.status -eq 409)

$accept = Call POST "$base/candidate/invitations/$token/accept" $null $null
Check 'Acceptance reports the assessment as ready' ($accept.status -eq 200 -and $accept.body.assessmentReady -eq $true)

$inspect = Call GET "$base/orgs/$($a.orgId)/applications/$($app.body.id)/session" $a.token $null
Check 'Accepted invitation created the session' ($inspect.status -eq 200 -and $inspect.body.status -eq 'READY')
Check 'Session is pinned to pipeline version 1' ($inspect.body.pipelineVersionNo -eq 1)

$accept2 = Call POST "$base/candidate/invitations/$token/accept" $null $null
$inspectAfter = Call GET "$base/orgs/$($a.orgId)/applications/$($app.body.id)/session" $a.token $null
Check 'Duplicate session prevented (re-accept is 410, still one session)' ($accept2.status -eq 410 -and $inspectAfter.body.status -eq 'READY')

# Second candidate for the forced-expiry scenario: accepted NOW so its
# session pins pipeline v1, before the snapshot-immutability edits below.
$appX = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p7.expiry-$stamp@example.com"; fullName = 'Xavier Expiry'; phone = $null }
$invX = Call POST "$base/orgs/$($a.orgId)/applications/$($appX.body.id)/invitations" $a.token $null
$tokenX = $invX.body.invitationUrl.Split('/')[-1]
Call POST "$base/candidate/invitations/$tokenX/accept" $null $null | Out-Null

# --- 4/5. Start: timers established server-side -------------------------------
$state = Call GET "$base/candidate/sessions/$token" $null $null
Check 'Runtime state resolves with the invitation token' ($state.status -eq 200 -and $state.body.status -eq 'READY' -and $state.body.totalSteps -eq 2)
Check 'READY state exposes no timer and no question content' ($null -eq $state.body.expiresAt -and $null -eq $state.body.currentStep -and $state.raw -notlike '*Spring IoC*')

$started = Call POST "$base/candidate/sessions/$token/start" $null $null
Check 'Session starts (READY -> IN_PROGRESS)' ($started.status -eq 200 -and $started.body.status -eq 'IN_PROGRESS')
# 600s + 300s of step work + 300s per-step transition allowance (x2).
Check 'Session deadline derived from step durations (1500s)' (([datetime]$started.body.expiresAt - [datetime]$started.body.startedAt).TotalSeconds -eq 1500)
$startedAgain = Call POST "$base/candidate/sessions/$token/start" $null $null
Check 'Session start is idempotent' ($startedAgain.status -eq 200 -and $startedAgain.body.startedAt -eq $started.body.startedAt)

$step1 = Call POST "$base/candidate/sessions/$token/steps/1/start" $null $null
Check 'First step becomes active with its questions' ($step1.status -eq 200 -and $step1.body.currentStep.status -eq 'IN_PROGRESS' -and $step1.body.currentStep.questions.Count -eq 1)
Check 'Step timer set server-side (600s)' (([datetime]$step1.body.currentStep.expiresAt - [datetime]$step1.body.currentStep.startedAt).TotalSeconds -eq 600)
Check 'QCM payload hides correctness' ($step1.raw -notlike '*correct*' -and $step1.raw -notlike '*explanation*')

# --- 10. Locked future step ----------------------------------------------------
$jump = Call POST "$base/candidate/sessions/$token/steps/2/start" $null $null
Check 'Future locked step cannot be started (409)' ($jump.status -eq 409)
$jumpAnswer = Call PUT "$base/candidate/sessions/$token/steps/2/answers/$qrocId" $null @{ payload = @{ text = 'bypass' } }
Check 'Locked step rejects answers (409)' ($jumpAnswer.status -eq 409)

# --- 6/7. Answers persist and survive reload -----------------------------------
$optionId = $step1.body.currentStep.questions[0].qcm.options[0].id
$save1 = Call PUT "$base/candidate/sessions/$token/steps/1/answers/$qcmId" $null @{ payload = @{ selectedOptionIds = @($optionId) } }
Check 'Answer autosave works' ($save1.status -eq 200 -and $save1.body.serverVersion -eq 1)
$save2 = Call PUT "$base/candidate/sessions/$token/steps/1/answers/$qcmId" $null @{ payload = @{ selectedOptionIds = @($optionId) } }
Check 'Autosave is an idempotent upsert (version bump, one row)' ($save2.status -eq 200 -and $save2.body.serverVersion -eq 2)
$rows = MySql "SELECT COUNT(*) FROM answers ans JOIN session_steps st ON ans.session_step_id = st.id JOIN sessions se ON st.session_id = se.id JOIN applications ap ON se.application_id = ap.id WHERE ap.public_id = '$($app.body.id)';"
if ($null -eq $rows) { Skip 'Answer rows deduplicated in DB' 'docker exec unavailable' }
else { Check 'Answer rows deduplicated in DB (one per step+question)' ($rows.Trim() -eq '1') "rows=$rows" }

$reload = Call GET "$base/candidate/sessions/$token" $null $null
$reloadedAnswer = $reload.body.currentStep.questions[0].answer
Check 'Answers survive reload (resume restores state)' ($reload.body.currentStep.status -eq 'IN_PROGRESS' -and $reloadedAnswer.payload.selectedOptionIds[0] -eq $optionId)
Check 'Resume keeps the original timer (no reset)' ($reload.body.currentStep.expiresAt -eq $step1.body.currentStep.expiresAt)

$badQuestion = Call PUT "$base/candidate/sessions/$token/steps/1/answers/$qrocId" $null @{ payload = @{ text = 'wrong step' } }
Check 'Question outside the step rejected (404)' ($badQuestion.status -eq 404)
$badPayload = Call PUT "$base/candidate/sessions/$token/steps/1/answers/$qcmId" $null @{ payload = @{ selectedOptionIds = @('not-a-real-option') } }
Check 'Tampered answer payload rejected (422)' ($badPayload.status -eq 422)

# --- 8. Timer is server-authoritative -------------------------------------------
$manipulated = Call PUT "$base/candidate/sessions/$token/steps/1/answers/$qcmId" $null @{ payload = @{ selectedOptionIds = @($optionId) }; startedAt = '2099-01-01T00:00:00'; expiresAt = '2099-01-01T00:00:00' }
$afterManipulation = Call GET "$base/candidate/sessions/$token" $null $null
Check 'Client timestamps never move server timers' ($manipulated.status -eq 200 -and $afterManipulation.body.currentStep.expiresAt -eq $step1.body.currentStep.expiresAt)

# --- 17/18. Snapshot immutability ------------------------------------------------
$draft2 = Call POST "$base/orgs/$($a.orgId)/questions/$qcmId/versions" $a.token $null
$v2 = if ($draft2.body.versionNo) { $draft2.body.versionNo } else { 2 }
$qcmContentV2 = $qcmContent.Clone(); $qcmContentV2.title = 'Live QCM v2 CHANGED'; $qcmContentV2.statement = 'CHANGED STATEMENT'
Call PATCH "$base/orgs/$($a.orgId)/questions/$qcmId/versions/$v2" $a.token @{ content = $qcmContentV2 } | Out-Null
Call POST "$base/orgs/$($a.orgId)/questions/$qcmId/versions/$v2/publish" $a.token $null | Out-Null
$afterQuestionEdit = Call GET "$base/candidate/sessions/$token" $null $null
$pinned = $afterQuestionEdit.body.currentStep.questions[0]
Check 'Question edit does not alter the running session (pinned version)' ($pinned.title -eq 'Live QCM v1' -and $pinned.statement -notlike '*CHANGED*')

$newSteps = @(@{ type = 'SCREENING'; title = 'Totally different step'; durationSec = 60; config = $null; questionSelection = $null })
Call PUT "$pipeUrl/draft" $a.token @{ name = $null; steps = $newSteps } | Out-Null
Call POST "$pipeUrl/versions/2/activate" $a.token $null | Out-Null
$afterPipelineEdit = Call GET "$base/candidate/sessions/$token" $null $null
Check 'Pipeline update does not alter the running session' ($afterPipelineEdit.body.totalSteps -eq 2 -and $afterPipelineEdit.body.steps[0].title -eq 'Knowledge check')
Check 'Recruiter inspection still shows pipeline version 1' ((Call GET "$base/orgs/$($a.orgId)/applications/$($app.body.id)/session" $a.token $null).body.pipelineVersionNo -eq 1)

# --- 11/12. Step submission + completion --------------------------------------------
$submit1 = Call POST "$base/candidate/sessions/$token/steps/1/submit" $null $null
Check 'Step submission unlocks the next step' ($submit1.status -eq 200 -and $submit1.body.completedSteps -eq 1 -and $submit1.body.currentStep.order -eq 2 -and $submit1.body.currentStep.status -eq 'AVAILABLE')
$lateSave = Call PUT "$base/candidate/sessions/$token/steps/1/answers/$qcmId" $null @{ payload = @{ selectedOptionIds = @($optionId) } }
Check 'Submitted step refuses further edits (409)' ($lateSave.status -eq 409)

Call POST "$base/candidate/sessions/$token/steps/2/start" $null $null | Out-Null
Call PUT "$base/candidate/sessions/$token/steps/2/answers/$qrocId" $null @{ payload = @{ text = 'Constructor injection via the IoC container.' } } | Out-Null
$submit2 = Call POST "$base/candidate/sessions/$token/steps/2/submit" $null $null
Check 'Final step submission completes the session' ($submit2.status -eq 200 -and $submit2.body.status -eq 'COMPLETED' -and $null -ne $submit2.body.completedAt)

# --- 13. Completed session is immutable ---------------------------------------------
$mutate = Call PUT "$base/candidate/sessions/$token/steps/2/answers/$qrocId" $null @{ payload = @{ text = 'post-completion tamper' } }
Check 'Completed session rejects answer mutation' ($mutate.status -in 409, 410)
$restart = Call POST "$base/candidate/sessions/$token/start" $null $null
Check 'Completed session cannot be restarted' ($restart.status -in 409, 410)
$recomplete = Call POST "$base/candidate/sessions/$token/complete" $null $null
Check 'Completion is idempotent (retry-safe)' ($recomplete.status -eq 200 -and $recomplete.body.completedAt -eq $submit2.body.completedAt)

# --- 9. Expired step/session cannot be modified (DB-forced) ---------------------------
Call POST "$base/candidate/sessions/$tokenX/start" $null $null | Out-Null
$stepX = Call POST "$base/candidate/sessions/$tokenX/steps/1/start" $null $null
$forced = MySql "UPDATE session_steps SET expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 1 MINUTE) WHERE status = 'IN_PROGRESS';"
if ($null -eq (MySql "SELECT 1;")) {
  Skip 'Expired step cannot be modified' 'docker exec unavailable to force expiry'
} else {
  $lateX = Call PUT "$base/candidate/sessions/$tokenX/steps/1/answers/$qcmId" $null @{ payload = @{ selectedOptionIds = @($optionId) } }
  Check 'Expired step rejects writes (410)' ($lateX.status -eq 410)
  MySql "UPDATE sessions SET expires_at = DATE_SUB(UTC_TIMESTAMP(), INTERVAL 1 MINUTE) WHERE status = 'IN_PROGRESS';" | Out-Null
  $expiredState = Call GET "$base/candidate/sessions/$tokenX" $null $null
  Check 'Overdue session finalized as EXPIRED server-side' ($expiredState.body.status -eq 'EXPIRED')
  $mutateX = Call POST "$base/candidate/sessions/$tokenX/steps/2/start" $null $null
  Check 'Expired session refuses every mutation (410)' ($mutateX.status -eq 410)
}

# --- 14/15. Token security -----------------------------------------------------------
$invalid = Call GET "$base/candidate/sessions/definitely-not-a-token-$stamp" $null $null
Check 'Invalid session token yields neutral 404' ($invalid.status -eq 404)

$revApp = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p7.revoked-$stamp@example.com"; fullName = 'Rita Revoked'; phone = $null }
$revInv = Call POST "$base/orgs/$($a.orgId)/applications/$($revApp.body.id)/invitations" $a.token $null
$revToken = $revInv.body.invitationUrl.Split('/')[-1]
Call POST "$base/orgs/$($a.orgId)/invitations/$($revInv.body.id)/revoke" $a.token $null | Out-Null
$revokedState = Call GET "$base/candidate/sessions/$revToken" $null $null
Check 'Revoked credential loses session access (410)' ($revokedState.status -eq 410)
# Consumed credentials cannot be revoked (by design): access to an accepted
# assessment is controlled through the application, not the dead invitation.
$revokeConsumed = Call POST "$base/orgs/$($a.orgId)/invitations/$($inv.body.id)/revoke" $a.token $null
Check 'Consumed invitation cannot be revoked (409, by design)' ($revokeConsumed.status -eq 409)

$crossInspect = Call GET "$base/orgs/$($b.orgId)/applications/$($app.body.id)/session" $b.token $null
Check 'Cross-tenant session inspection denied (404)' ($crossInspect.status -eq 404)
$anonInspect = Call GET "$base/orgs/$($a.orgId)/applications/$($app.body.id)/session" $null $null
Check 'Unauthenticated recruiter inspection denied (401)' ($anonInspect.status -eq 401)

# --- 16. Audit events (DB check) --------------------------------------------------------
$audit = MySql "SELECT DISTINCT action FROM audit_logs WHERE action LIKE 'SESSION%';"
if ($null -eq $audit) {
  Skip 'Session audit events recorded' 'docker exec unavailable'
} else {
  $auditText = $audit -join ' '
  $required = @('SESSION_CREATED', 'SESSION_STARTED', 'SESSION_STEP_STARTED', 'SESSION_ANSWER_SAVED', 'SESSION_STEP_SUBMITTED', 'SESSION_COMPLETED', 'SESSION_EXPIRED')
  $missing = @($required | Where-Object { $auditText -notlike "*$_*" })
  Check 'Session audit events recorded' ($missing.Count -eq 0) "missing: $($missing -join ',')"
  $leak = MySql "SELECT COUNT(*) FROM audit_logs WHERE action = 'SESSION_ANSWER_SAVED' AND (metadata_json LIKE '%selectedOptionIds%' OR metadata_json LIKE '%Constructor injection%');"
  Check 'Audit never stores answer contents' ($leak.Trim() -eq '0')
}

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
