# Live validation — Prompt 08 (secure code execution & runner).
# Requires: docker compose stack (mysql/redis/rabbitmq/minio) + the runner
# profile up, and the backend running on localhost:8080.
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
  $email = "p8-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P8 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $me = Call GET "$base/me" $login.body.accessToken $null
  return @{ token = $login.body.accessToken; orgId = $me.body.organizations[0].id }
}

# Polls one run until it reaches a terminal state (or times out).
function WaitRun([string]$token, [string]$runId, [int]$timeoutSec = 90) {
  $last = $null
  for ($i = 0; $i -lt $timeoutSec; $i++) {
    $last = Call GET "$base/candidate/sessions/$token/steps/1/code-runs/$runId" $null $null
    if ($last.body.terminal -eq $true) { return $last }
    Start-Sleep -Seconds 1
  }
  return $last
}

# --- 0. Runner health + test bundle staging -----------------------------------
$runnerHealth = docker inspect --format '{{.State.Health.Status}}' aia-runner 2>$null
Check 'Runner container is healthy' ($runnerHealth -eq 'healthy') "status=$runnerHealth"

$bundleKey = "question-tests/live-p8-sum-$stamp.json"
$bundle = @{
  format = 'aia-tests-v1'
  cases  = @(
    @{ name = 'adds small numbers'; hidden = $false; stdin = "1 2`n"; expectedStdout = "3`n" },
    @{ name = 'adds negatives'; hidden = $false; stdin = "-5 3`n"; expectedStdout = "-2`n" },
    @{ name = 'SECRET hidden big numbers'; hidden = $true; stdin = "1000000 2345678`n"; expectedStdout = "3345678`n" }
  )
} | ConvertTo-Json -Depth 5
$bundleFile = Join-Path $env:TEMP "p8-bundle-$stamp.json"
# WriteAllText writes UTF-8 WITHOUT BOM (Set-Content -Encoding utf8 adds one).
[System.IO.File]::WriteAllText($bundleFile, $bundle)
docker cp $bundleFile aia-minio:/tmp/p8-bundle.json | Out-Null
docker exec aia-minio mc alias set live http://localhost:9000 aia_minio aia_local_only | Out-Null
docker exec aia-minio mc cp /tmp/p8-bundle.json "live/aia-code/$bundleKey" | Out-Null
Remove-Item $bundleFile -ErrorAction SilentlyContinue
Check 'Test bundle staged in aia-code' ($LASTEXITCODE -eq 0) $bundleKey

# --- 1. Recruiter fixture: CODE question + activated pipeline ------------------
$a = NewTenant 'orga'
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = "P8 Live $stamp" }
$codeContent = @{
  title = 'Live P8 Sum'; statement = 'Read two integers from stdin and print their sum.'
  difficulty = 2; durationHintSec = 600; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  codeTasks = @(@{
    language = 'PYTHON'
    starterCode = "a, b = map(int, input().split())`nprint(0)"
    testBundleRef = $bundleKey
    timeLimitSec = 3
    memoryLimitMb = 128
    hiddenTests = $true
  })
}
$q = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'CODE'; content = $codeContent }
Call POST "$base/orgs/$($a.orgId)/questions/$($q.body.id)/publish" $a.token $null | Out-Null
$qId = $q.body.id

$qrocContent = @{
  title = 'Live P8 QROC'; statement = 'Explain your solution.'; difficulty = 1
  durationHintSec = 300; points = 5
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qroc = @{ expectedAnswer = 'n/a'; acceptedAnswers = @(); caseSensitive = $false }
}
$qroc = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$($a.orgId)/questions/$($qroc.body.id)/publish" $a.token $null | Out-Null

$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'Live P8 Backend Engineer'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'Live P8 pipeline'; templateId = $null }
$pipeUrl = "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)"
# A second step keeps the session running after step-1 submission, so the
# "no runs after submit / results stay readable" semantics can be verified.
$steps = @(
  @{ type = 'CODE'; title = 'Coding exercise'; durationSec = 1800; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qId }) } },
  @{ type = 'QROC'; title = 'Debrief'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qroc.body.id }) } }
)
Call PUT "$pipeUrl/draft" $a.token @{ name = $null; steps = $steps } | Out-Null
$act = Call POST "$pipeUrl/versions/1/activate" $a.token $null
Check 'Recruiter fixture ready (CODE question + activated pipeline)' ($act.status -eq 200)

$app = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p8.candidate-$stamp@example.com"; fullName = 'Cody Candidate'; phone = $null }
$inv = Call POST "$base/orgs/$($a.orgId)/applications/$($app.body.id)/invitations" $a.token @{ expiresInDays = 7 }
$token = $inv.body.invitationUrl.Split('/')[-1]
Call POST "$base/candidate/invitations/$token/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$token/start" $null $null | Out-Null
$step1 = Call POST "$base/candidate/sessions/$token/steps/1/start" $null $null
$task = $step1.body.currentStep.questions[0].code[0]
Check 'CODE step exposes starter code, never the test bundle' (
  $task.language -eq 'PYTHON' -and $task.starterCode -like '*print(0)*' `
  -and $step1.raw -notlike '*testBundleRef*' -and $step1.raw -notlike '*question-tests*')

$runsUrl = "$base/candidate/sessions/$token/steps/1/code-runs"

# --- 2. Passing run: end-to-end through RabbitMQ, MinIO and the sandbox --------
$goodSource = "a, b = map(int, input().split())`nprint(a + b)"
$run1 = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = $goodSource }
Check 'Run request accepted (202 QUEUED)' ($run1.status -eq 202 -and $run1.body.status -eq 'QUEUED' -and $run1.body.terminal -eq $false)

$done1 = WaitRun $token $run1.body.runId
Check 'Run executed to COMPLETED (all tests green)' ($done1.body.status -eq 'COMPLETED' -and $done1.body.terminal -eq $true)
Check 'Test summary: 3/3 passed incl. 1/1 hidden (aggregate only)' (
  $done1.body.tests.total -eq 3 -and $done1.body.tests.passed -eq 3 `
  -and $done1.body.tests.hiddenTotal -eq 1 -and $done1.body.tests.hiddenPassed -eq 1)
Check 'Hidden test content never reaches the candidate' (
  $done1.body.tests.cases.Count -eq 2 -and $done1.raw -notlike '*SECRET*')
Check 'Run reports duration (real sandbox execution)' ($done1.body.durationMs -gt 0)

$state = Call GET "$base/candidate/sessions/$token" $null $null
$savedAnswer = $state.body.currentStep.questions[0].answer.payload
Check 'The executed source is the saved answer (single source of truth)' (
  $savedAnswer.code -eq $goodSource -and $savedAnswer.language -eq 'PYTHON')

# --- 3. Run policy: cooldown, one in-flight run --------------------------------
$tooSoon = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = $goodSource }
Check 'Cooldown between runs enforced (429 RUN_COOLDOWN)' ($tooSoon.status -eq 429 -and $tooSoon.raw -like '*RUN_COOLDOWN*')

Start-Sleep -Seconds 6
$failSource = "a, b = map(int, input().split())`nprint(a - b)"
$run2 = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = $failSource }
$conflict = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = $failSource }
Check 'Only one in-flight run per question (409 RUN_IN_PROGRESS)' ($conflict.status -eq 409 -and $conflict.raw -like '*RUN_IN_PROGRESS*')

$done2 = WaitRun $token $run2.body.runId
Check 'Failing code yields TEST_FAILURE with per-case detail' (
  $done2.body.status -eq 'TEST_FAILURE' -and $done2.body.tests.failed -ge 1 `
  -and $done2.body.tests.cases.Count -eq 2)

# --- 4. Runtime error and time limit in the sandbox -----------------------------
Start-Sleep -Seconds 6
$run3 = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = "raise RuntimeError('boom')" }
$done3 = WaitRun $token $run3.body.runId
Check 'Crashing code classified RUNTIME_ERROR' ($done3.body.status -eq 'RUNTIME_ERROR')

Start-Sleep -Seconds 6
$run4 = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = "while True:`n    pass" }
$done4 = WaitRun $token $run4.body.runId 60
Check 'Infinite loop killed at the 3s limit (TIME_LIMIT_EXCEEDED)' ($done4.body.status -eq 'TIME_LIMIT_EXCEEDED')

# --- 5. Language and payload validation ----------------------------------------
Start-Sleep -Seconds 6
$wrongLang = Call POST $runsUrl $null @{ questionId = $qId; language = 'JAVASCRIPT'; sourceCode = 'console.log(1)' }
Check 'Language not offered by the question rejected (422)' ($wrongLang.status -eq 422 -and $wrongLang.raw -like '*INVALID_ANSWER_PAYLOAD*')

# --- 6. Ownership isolation ------------------------------------------------------
$app2 = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "p8.other-$stamp@example.com"; fullName = 'Otto Other'; phone = $null }
$inv2 = Call POST "$base/orgs/$($a.orgId)/applications/$($app2.body.id)/invitations" $a.token $null
$token2 = $inv2.body.invitationUrl.Split('/')[-1]
Call POST "$base/candidate/invitations/$token2/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$token2/start" $null $null | Out-Null
Call POST "$base/candidate/sessions/$token2/steps/1/start" $null $null | Out-Null
$foreign = Call GET "$base/candidate/sessions/$token2/steps/1/code-runs/$($run1.body.runId)" $null $null
Check 'Another session cannot read the run (neutral 404)' ($foreign.status -eq 404)
$foreignList = Call GET "$base/candidate/sessions/$token2/steps/1/code-runs?questionId=$qId" $null $null
Check 'Another session sees an empty run history' ($foreignList.body.runs.Count -eq 0)

$badToken = Call POST "$base/candidate/sessions/not-a-token-$stamp/steps/1/code-runs" $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = 'x' }
Check 'Invalid token yields neutral 404' ($badToken.status -eq 404)

# --- 7. Run history + budget -----------------------------------------------------
$history = Call GET "$base/candidate/sessions/$token/steps/1/code-runs?questionId=$qId" $null $null
Check 'Run history returns all runs newest first with a budget' (
  $history.body.runs.Count -eq 4 -and $history.body.remainingRuns -eq 16 `
  -and $history.body.runs[0].runId -eq $run4.body.runId)

# --- 8. Submitted step refuses further runs --------------------------------------
Call POST "$base/candidate/sessions/$token/steps/1/submit" $null $null | Out-Null
$late = Call POST $runsUrl $null @{ questionId = $qId; language = 'PYTHON'; sourceCode = $goodSource }
Check 'Submitted step refuses new runs (409 STEP_NOT_ACTIVE)' ($late.status -eq 409 -and $late.raw -like '*STEP_NOT_ACTIVE*')
$readBack = Call GET "$base/candidate/sessions/$token/steps/1/code-runs/$($run1.body.runId)" $null $null
Check 'Run results stay readable after submission (evidence)' ($readBack.status -eq 200 -and $readBack.body.status -eq 'COMPLETED')

# --- 9. Persistence + audit (DB checks) -------------------------------------------
$rows = MySql "SELECT COUNT(*) FROM code_runs;"
if ($null -eq $rows) {
  Skip 'code_runs rows persisted' 'docker exec unavailable'
} else {
  Check 'code_runs rows persisted with hashes and refs' ([int]$rows.Trim() -ge 4)
  $noSource = MySql "SELECT COUNT(*) FROM code_runs WHERE source_object_key NOT LIKE 'runs/%';"
  Check 'Sources referenced by object key only (never inline)' ($noSource.Trim() -eq '0')
  $audit = MySql "SELECT DISTINCT action FROM audit_logs WHERE action LIKE 'CODE_RUN%';"
  $auditText = $audit -join ' '
  Check 'Code-run audit events recorded' ($auditText -like '*CODE_RUN_REQUESTED*' -and $auditText -like '*CODE_RUN_COMPLETED*') $auditText
  $leak = MySql "SELECT COUNT(*) FROM audit_logs WHERE action LIKE 'CODE_RUN%' AND (metadata_json LIKE '%print(%' OR metadata_json LIKE '%RuntimeError%');"
  Check 'Audit never stores source code' ($leak.Trim() -eq '0')
}

# --- 10. OpenAPI documents the new endpoints ---------------------------------------
$api = Call GET 'http://localhost:8080/v3/api-docs' $null $null
Check 'OpenAPI documents the code-run endpoints' (
  $api.raw -like '*code-runs*' -and $api.raw -like '*Run queued*')

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
