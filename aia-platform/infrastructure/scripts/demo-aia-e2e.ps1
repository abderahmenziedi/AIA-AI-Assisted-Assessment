# =============================================================================
# AIA - reproducible end-to-end demo dataset (phase P13).
#
# Demonstrates the full product journey against the local Docker stack:
#   organization -> recruiter -> skills -> questions -> job -> pipeline
#   -> invitations -> candidate sessions -> code execution -> scoring
#   -> workspace (notes, decisions) -> analytics
#
# Dataset (synthetic people only, never real data):
#   Job "Senior Backend Engineer", pipeline = QCM x3 -> CODE -> QROC
#   Alice Fontaine   strong  (~100%, COMPLETED)            -> HIRE
#   Yassine Ben Ali  medium  (~73%,  COMPLETED)            -> MAYBE
#   Marc Dubois      weak    (~20%,  COMPLETED)            -> NO_HIRE
#   Sara Mansouri    QROC pending -> MANUAL_REVIEW_REQUIRED (AI assist demo)
#   Omar Trabelsi    started but never completed           -> IN PROGRESS
#   + a second job with one invited-not-started candidate.
#
# Safe to rerun: the fixed demo accounts are reused when they already exist.
#
# Requires: docker compose stack up (mysql/redis/rabbitmq/minio/backend)
# plus the runner profile for the code step (the script starts it if needed).
# =============================================================================
param([string] $BaseUrl = 'http://localhost:8080/api/v1')
$ErrorActionPreference = 'Stop'
# Points the journey at a running API (local stack by default, or e.g. the VM).
$base = $BaseUrl
$stamp = Get-Date -Format 'HHmmss'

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
    $raw = $null
    try {
      $reader = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream())
      $raw = $reader.ReadToEnd()
    } catch {}
    return @{ status = $status; body = ($raw | ConvertFrom-Json); raw = $raw }
  }
}

function WaitRun([string]$token, [int]$step, [string]$runId, [int]$timeoutSec = 120) {
  for ($i = 0; $i -lt $timeoutSec; $i++) {
    $last = Call GET "$base/candidate/sessions/$token/steps/$step/code-runs/$runId" $null $null
    if ($last.body -and $last.body.terminal -eq $true) { return $last }
    Start-Sleep -Seconds 1
  }
  throw "Code run $runId did not reach a terminal state within $timeoutSec s"
}

# --- 0. Runner availability ---------------------------------------------------
$runnerHealth = docker inspect --format '{{.State.Health.Status}}' aia-runner 2>$null
if ($runnerHealth -ne 'healthy') {
  Write-Output "Runner not healthy ($runnerHealth) - starting the runner profile..."
  docker compose --profile runner up -d runner | Out-Null
  for ($i = 0; $i -lt 60; $i++) {
    Start-Sleep -Seconds 2
    $runnerHealth = docker inspect --format '{{.State.Health.Status}}' aia-runner 2>$null
    if ($runnerHealth -eq 'healthy') { break }
  }
}
if ($runnerHealth -ne 'healthy') { throw "Runner container is not healthy: $runnerHealth" }
Write-Output "Runner: healthy"

# --- 1. Code test bundle staged in MinIO (never visible to candidates) --------
$bundleKey = "question-tests/demo-sum-$stamp.json"
$bundle = @{
  format = 'aia-tests-v1'
  cases  = @(
    @{ name = 'adds small numbers'; hidden = $false; stdin = "1 2`n"; expectedStdout = "3`n" },
    @{ name = 'adds negatives';     hidden = $false; stdin = "-5 3`n"; expectedStdout = "-2`n" },
    @{ name = 'edge: zero operand'; hidden = $true;  stdin = "7 0`n";  expectedStdout = "7`n" }
  )
} | ConvertTo-Json -Depth 5
$bundleFile = Join-Path $env:TEMP "demo-bundle-$stamp.json"
# WriteAllText writes UTF-8 WITHOUT BOM (Set-Content -Encoding utf8 adds one).
[System.IO.File]::WriteAllText($bundleFile, $bundle)
docker cp $bundleFile aia-minio:/tmp/demo-bundle.json | Out-Null
docker exec aia-minio mc alias set demo http://localhost:9000 aia_minio aia_local_only | Out-Null
docker exec aia-minio mc cp /tmp/demo-bundle.json "demo/aia-code/$bundleKey" | Out-Null
Remove-Item $bundleFile -ErrorAction SilentlyContinue
Write-Output "Test bundle staged: $bundleKey"

# --- 2. Recruiter + organization ----------------------------------------------
$email = 'sarah.martin@demo.aia'
$password = 'Demo!23456'
Call POST "$base/auth/register" $null @{ email = $email; password = $password; fullName = 'Sarah Martin' } | Out-Null
$login = Call POST "$base/auth/login" $null @{ email = $email; password = $password }
$token = $login.body.accessToken
$me = Call GET "$base/me" $token $null
$orgId = $me.body.organizations[0].id
Write-Output "Recruiter: $email (org $orgId)"

# --- 2b. Interviewer + admin accounts ----------------------------------------
# Registration creates each identity with a private bootstrap organization.
# The local MySQL step below grants both accounts memberships in Sarah's demo
# organization with their intended system roles.
$interviewerEmail = 'alex.interviewer@demo.aia'
$adminEmail = 'olivia.admin@demo.aia'
Call POST "$base/auth/register" $null @{ email = $interviewerEmail; password = $password; fullName = 'Alex Interviewer' } | Out-Null
Call POST "$base/auth/register" $null @{ email = $adminEmail; password = $password; fullName = 'Olivia Admin' } | Out-Null

$membershipSql = @"
INSERT INTO organization_members (org_id, user_id, role_id, status, created_at)
SELECT target.id, u.id, r.id, 'ACTIVE', CURRENT_TIMESTAMP(3)
FROM organizations target
JOIN users u ON u.email IN ('$interviewerEmail', '$adminEmail')
JOIN roles r ON r.name = CASE
    WHEN u.email = '$interviewerEmail' THEN 'INTERVIEWER'
    ELSE 'ADMIN'
END AND r.org_id IS NULL
WHERE target.public_id = '$orgId'
  AND NOT EXISTS (
    SELECT 1 FROM organization_members existing
    WHERE existing.org_id = target.id AND existing.user_id = u.id
  );
"@
$membershipSqlFile = Join-Path $env:TEMP "demo-memberships-$stamp.sql"
[System.IO.File]::WriteAllText($membershipSqlFile, $membershipSql)
docker cp $membershipSqlFile aia-mysql:/tmp/demo-memberships.sql | Out-Null
docker exec aia-mysql mysql -uaia -paia_local_only aia -N -B -e "source /tmp/demo-memberships.sql" | Out-Null
Remove-Item $membershipSqlFile -ErrorAction SilentlyContinue
Write-Output "Interviewer: $interviewerEmail (password: $password)"
Write-Output "Admin: $adminEmail (password: $password)"

# --- 3. Skills ------------------------------------------------------------------
$skillJava  = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Java' }).body.id
$skillSpring = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Spring' }).body.id
$skillSql   = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'SQL' }).body.id
$skillAlgo  = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Algorithms' }).body.id

# --- 4. Questions (published) ---------------------------------------------------
function NewQcm([string]$title, [string]$statement, $skillId, [string[]]$options, [int]$correct, [string]$explanation) {
  $content = @{
    title = $title; statement = $statement; difficulty = 3
    durationHintSec = 300; points = 10
    skills = @(@{ skillId = $skillId; weight = 1 })
    qcm = @{
      mode = 'SINGLE'
      options = @($options | ForEach-Object { @{ text = $_ } })
      correctOptions = @($correct)
      explanation = $explanation
    }
  }
  $q = Call POST "$base/orgs/$orgId/questions" $token @{ type = 'QCM'; content = $content }
  Call POST "$base/orgs/$orgId/questions/$($q.body.id)/publish" $token $null | Out-Null
  return $q.body.id
}

$qcm1 = NewQcm 'Spring core container' 'What is the Spring ApplicationContext primarily?' $skillSpring `
  @('An inversion-of-control bean container', 'A relational database engine', 'A message broker') 0 `
  'The ApplicationContext is the IoC container managing bean lifecycles.'
$qcm2 = NewQcm 'Hash lookup complexity' 'Which structure provides O(1) average-case lookup?' $skillAlgo `
  @('A balanced binary search tree', 'A hash table', 'A B-tree') 1 `
  'Hash tables average constant-time lookup; trees are logarithmic.'
$qcm3 = NewQcm 'SQL join semantics' 'Which join returns only rows matching in BOTH tables?' $skillSql `
  @('INNER JOIN', 'LEFT JOIN', 'FULL OUTER JOIN') 0 `
  'INNER JOIN keeps only matching rows; outer joins preserve unmatched sides.'

$codeContent = @{
  title = 'Sum two integers'; statement = 'Read two space-separated integers from stdin and print their sum.'
  difficulty = 2; durationHintSec = 900; points = 10
  skills = @(@{ skillId = $skillAlgo; weight = 1 })
  codeTasks = @(@{
    language = 'PYTHON'
    starterCode = "a, b = map(int, input().split())`nprint(0)"
    testBundleRef = $bundleKey
    timeLimitSec = 3
    memoryLimitMb = 128
    hiddenTests = $true
  })
}
$codeQ = Call POST "$base/orgs/$orgId/questions" $token @{ type = 'CODE'; content = $codeContent }
Call POST "$base/orgs/$orgId/questions/$($codeQ.body.id)/publish" $token $null | Out-Null

$qrocContent = @{
  title = 'Dependency management concept'
  statement = 'Name the core Spring design pattern that supplies collaborators to a bean.'
  difficulty = 2; durationHintSec = 300; points = 10
  skills = @(@{ skillId = $skillSpring; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qrocQ = Call POST "$base/orgs/$orgId/questions" $token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$orgId/questions/$($qrocQ.body.id)/publish" $token $null | Out-Null
Write-Output "Questions published: 3 QCM + 1 CODE + 1 QROC"

# --- 5. Job + pipeline ------------------------------------------------------------
$job = Call POST "$base/orgs/$orgId/jobs" $token @{
  title = 'Senior Backend Engineer'; description = 'Own our core platform services.'
  seniorityLevel = 'SENIOR'; location = 'Paris'; stack = @('Java', 'Spring', 'MySQL'); salaryRange = $null
}
$pipe = Call POST "$base/orgs/$orgId/jobs/$($job.body.id)/pipelines" $token @{ name = 'Senior backend pipeline'; templateId = $null }
$pipeUrl = "$base/orgs/$orgId/jobs/$($job.body.id)/pipelines/$($pipe.body.id)"
$steps = @(
  @{ type = 'QCM'; title = 'Knowledge check'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcm1 }, @{ questionId = $qcm2 }, @{ questionId = $qcm3 }) } },
  @{ type = 'CODE'; title = 'Coding exercise'; durationSec = 1800; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $codeQ.body.id }) } },
  @{ type = 'QROC'; title = 'Short answer'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qrocQ.body.id }) } }
)
Call PUT "$pipeUrl/draft" $token @{ name = $null; steps = $steps } | Out-Null
$act = Call POST "$pipeUrl/versions/1/activate" $token $null
if ($act.status -ne 200) { throw "Pipeline activation failed: $($act.raw)" }
$opened = Call POST "$base/orgs/$orgId/jobs/$($job.body.id)/status" $token @{ status = 'OPEN' }
if ($opened.status -ne 200) { throw "Job DRAFT->OPEN transition failed: $($opened.raw)" }
Write-Output "Job + pipeline activated, job opened: $($job.body.id)"

# --- 6. Candidate flows -------------------------------------------------------------
# QCM correct indexes: q1=0, q2=1, q3=0.
function InviteCandidate([string]$label, [string]$name) {
  $app = Call POST "$base/orgs/$orgId/jobs/$($job.body.id)/applications" $token @{ email = "$label-$stamp@demo.aia"; fullName = $name; phone = $null }
  $inv = Call POST "$base/orgs/$orgId/applications/$($app.body.id)/invitations" $token @{ expiresInDays = 7 }
  return @{ applicationId = $app.body.id; token = $inv.body.invitationUrl.Split('/')[-1] }
}

function RunSession($cand, [int[]]$qcmPicks, [string]$codeSource, [string]$qrocText, [bool]$finishQroc) {
  $t = $cand.token
  Call POST "$base/candidate/invitations/$t/accept" $null $null | Out-Null
  Call POST "$base/candidate/sessions/$t/start" $null $null | Out-Null

  $step1 = Call POST "$base/candidate/sessions/$t/steps/1/start" $null $null
  $qs = $step1.body.currentStep.questions
  for ($i = 0; $i -lt 3; $i++) {
    $optId = $qs[$i].qcm.options[$qcmPicks[$i]].id
    Call PUT "$base/candidate/sessions/$t/steps/1/answers/$($qs[$i].questionId)" $null @{ payload = @{ selectedOptionIds = @($optId) } } | Out-Null
  }
  Call POST "$base/candidate/sessions/$t/steps/1/submit" $null $null | Out-Null

  $step2 = Call POST "$base/candidate/sessions/$t/steps/2/start" $null $null
  $codeQid = $step2.body.currentStep.questions[0].questionId
  $run = Call POST "$base/candidate/sessions/$t/steps/2/code-runs" $null @{ questionId = $codeQid; language = 'PYTHON'; sourceCode = $codeSource }
  if ($run.status -ne 202) { throw "Code run rejected: $($run.raw)" }
  $done = WaitRun $t 2 $run.body.runId
  Call POST "$base/candidate/sessions/$t/steps/2/submit" $null $null | Out-Null

  $step3 = Call POST "$base/candidate/sessions/$t/steps/3/start" $null $null
  $qrocQid = $step3.body.currentStep.questions[0].questionId
  if ($finishQroc) {
    Call PUT "$base/candidate/sessions/$t/steps/3/answers/$qrocQid" $null @{ payload = @{ text = $qrocText } } | Out-Null
  }
  Call POST "$base/candidate/sessions/$t/steps/3/submit" $null $null | Out-Null
  Call POST "$base/candidate/sessions/$t/complete" $null $null | Out-Null
  return $done
}

$goodSource  = "a, b = map(int, input().split())`nprint(a + b)"
# Plausible junior mistake: mishandles a zero operand (fails the hidden edge case).
$midSource   = "a, b = map(int, input().split())`nif a == 0 or b == 0:`n    print(0)`nelse:`n    print(a + b)"
$weakSource  = "a, b = map(int, input().split())`nprint(a * b)"

Write-Output '--- Candidate A (strong) ---'
$candA = InviteCandidate 'alice.fontaine' 'Alice Fontaine'
RunSession $candA @(0, 1, 0) $goodSource 'Dependency injection' $true | Out-Null

Write-Output '--- Candidate B (medium) ---'
$candB = InviteCandidate 'yassine.benali' 'Yassine Ben Ali'
RunSession $candB @(0, 1, 2) $midSource 'DI' $true | Out-Null

Write-Output '--- Candidate C (weak) ---'
$candC = InviteCandidate 'marc.dubois' 'Marc Dubois'
RunSession $candC @(1, 1, 2) $weakSource '' $false | Out-Null

Write-Output '--- Candidate D (manual review) ---'
$candD = InviteCandidate 'sara.mansouri' 'Sara Mansouri'
RunSession $candD @(0, 1, 0) $goodSource 'Inversion of control container wiring' $true | Out-Null

Write-Output '--- Candidate E (incomplete) ---'
$candE = InviteCandidate 'omar.trabelsi' 'Omar Trabelsi'
Call POST "$base/candidate/invitations/$($candE.token)/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$($candE.token)/start" $null $null | Out-Null
$stepE = Call POST "$base/candidate/sessions/$($candE.token)/steps/1/start" $null $null
$qE = $stepE.body.currentStep.questions[0]
Call PUT "$base/candidate/sessions/$($candE.token)/steps/1/answers/$($qE.questionId)" $null @{ payload = @{ selectedOptionIds = @($qE.qcm.options[0].id) } } | Out-Null

# --- 7. Scoring ---------------------------------------------------------------------
$scoreA = (Call POST "$base/orgs/$orgId/applications/$($candA.applicationId)/score" $token @{}).body
$scoreB = (Call POST "$base/orgs/$orgId/applications/$($candB.applicationId)/score" $token @{}).body
$scoreC = (Call POST "$base/orgs/$orgId/applications/$($candC.applicationId)/score" $token @{}).body
$scoreD = (Call POST "$base/orgs/$orgId/applications/$($candD.applicationId)/score" $token @{}).body
Write-Output ("Scores: A={0}% ({1})  B={2}% ({3})  C={4}% ({5})  D={6}" -f `
  $scoreA.totals.percent, $scoreA.state, $scoreB.totals.percent, $scoreB.state, `
  $scoreC.totals.percent, $scoreC.state, $scoreD.state)

# --- 8. Workspace: notes + decisions --------------------------------------------------
Call POST "$base/orgs/$orgId/applications/$($candA.applicationId)/notes" $token @{ body = 'Outstanding across the board - fast-track to offer.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candA.applicationId)/decision" $token @{ decision = 'HIRE'; reason = 'Top score with clean evidence at every step.'; expectedCurrent = 'NONE' } | Out-Null

Call POST "$base/orgs/$orgId/applications/$($candB.applicationId)/notes" $token @{ body = 'Solid fundamentals; probe zero-edge reasoning in a follow-up.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candB.applicationId)/decision" $token @{ decision = 'MAYBE'; reason = 'Good overall, but the hidden edge case exposed gaps.'; expectedCurrent = 'NONE' } | Out-Null

Call POST "$base/orgs/$orgId/applications/$($candC.applicationId)/notes" $token @{ body = 'Does not meet the bar for a senior role.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candC.applicationId)/decision" $token @{ decision = 'NO_HIRE'; reason = 'Fundamental gaps on both knowledge and coding evidence.'; expectedCurrent = 'NONE' } | Out-Null

# --- 9. Second job for list/funnel variety ---------------------------------------------
$job2 = Call POST "$base/orgs/$orgId/jobs" $token @{
  title = 'Frontend Developer'; description = 'Build our candidate-facing experience.'
  seniorityLevel = 'MID'; location = 'Remote'; stack = @('Angular', 'TypeScript'); salaryRange = $null
}
$app2 = Call POST "$base/orgs/$orgId/jobs/$($job2.body.id)/applications" $token @{ email = "nour.haddad-$stamp@demo.aia"; fullName = 'Nour Haddad'; phone = $null }
Call POST "$base/orgs/$orgId/applications/$($app2.body.id)/invitations" $token @{ expiresInDays = 7 } | Out-Null

# --- 10. Summary ------------------------------------------------------------------------
Write-Output ''
Write-Output '================ DEMO DATASET READY ================'
Write-Output "Recruiter login : $email"
Write-Output "Password        : $password"
Write-Output "Organization    : $orgId"
Write-Output "Main job        : $($job.body.id)  (Senior Backend Engineer)"
Write-Output "Second job      : $($job2.body.id)  (Frontend Developer, 1 invited candidate)"
Write-Output "Application A   : $($candA.applicationId)  strong  -> HIRE"
Write-Output "Application B   : $($candB.applicationId)  medium  -> MAYBE"
Write-Output "Application C   : $($candC.applicationId)  weak    -> NO_HIRE"
Write-Output "Application D   : $($candD.applicationId)  MANUAL_REVIEW_REQUIRED (QROC, AI assist demo)"
Write-Output "Application E   : $($candE.applicationId)  incomplete (session in progress)"
Write-Output ''
Write-Output 'Open http://localhost:4200 , sign in with the credentials above, then:'
Write-Output '  Dashboard -> Jobs -> Senior Backend Engineer -> Candidates -> open a workspace.'
Write-Output '  Application D shows the QROC manual review + AI assistance flow.'
Write-Output '  Analytics dashboard and the job Analytics tab now have real data.'
