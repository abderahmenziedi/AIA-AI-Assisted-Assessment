# =============================================================================
# AIA - Wael demo profile + rich synthetic dataset.
#
# Creates a recruiter account named Wael, then injects a realistic volume of
# data for demo scenarios: skills, question bank, two jobs, pipelines,
# invitations, candidate sessions, scoring, workspace notes/decisions.
#
# Safe to rerun: each run uses timestamped emails, so records do not collide.
# =============================================================================
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'

function Call($method, $url, $token, $body) {
  $headers = @{}
  if ($token) { $headers['Authorization'] = "Bearer $token" }
  $params = @{ Method = $method; Uri = $url; Headers = $headers; ContentType = 'application/json' }
  if ($null -ne $body) { $params['Body'] = ($body | ConvertTo-Json -Depth 16) }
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
  throw "Code run $runId did not reach a terminal state within $timeoutSec seconds"
}

function EnsureRunnerHealthy() {
  $runnerHealth = docker inspect --format '{{.State.Health.Status}}' aia-runner 2>$null
  if ($runnerHealth -ne 'healthy') {
    Write-Output "Runner not healthy ($runnerHealth) - starting runner profile..."
    docker compose --profile runner up -d runner | Out-Null
    for ($i = 0; $i -lt 60; $i++) {
      Start-Sleep -Seconds 2
      $runnerHealth = docker inspect --format '{{.State.Health.Status}}' aia-runner 2>$null
      if ($runnerHealth -eq 'healthy') { break }
    }
  }
  if ($runnerHealth -ne 'healthy') { throw "Runner container is not healthy: $runnerHealth" }
}

function StageBundle([string]$key, [string]$tmpName) {
  $bundle = @{
    format = 'aia-tests-v1'
    cases = @(
      @{ name = 'small positive numbers'; hidden = $false; stdin = "1 2`n"; expectedStdout = "3`n" },
      @{ name = 'with negative'; hidden = $false; stdin = "-5 3`n"; expectedStdout = "-2`n" },
      @{ name = 'zero edge case'; hidden = $true; stdin = "7 0`n"; expectedStdout = "7`n" }
    )
  } | ConvertTo-Json -Depth 6

  $bundleFile = Join-Path $env:TEMP $tmpName
  [System.IO.File]::WriteAllText($bundleFile, $bundle)
  docker cp $bundleFile aia-minio:/tmp/$tmpName | Out-Null
  docker exec aia-minio mc alias set demo http://localhost:9000 aia_minio aia_local_only | Out-Null
  docker exec aia-minio mc cp "/tmp/$tmpName" "demo/aia-code/$key" | Out-Null
  Remove-Item $bundleFile -ErrorAction SilentlyContinue
}

function InviteCandidate([string]$orgId, [string]$jobId, [string]$token, [string]$label, [string]$fullName) {
  $app = Call POST "$base/orgs/$orgId/jobs/$jobId/applications" $token @{
    email = "$label-$stamp@wael.demo"
    fullName = $fullName
    phone = $null
  }
  if ($app.status -ne 201) { throw "Application creation failed for ${fullName}: $($app.raw)" }

  $inv = Call POST "$base/orgs/$orgId/applications/$($app.body.id)/invitations" $token @{ expiresInDays = 7 }
  if ($inv.status -ne 201) { throw "Invitation creation failed for ${fullName}: $($inv.raw)" }

  return @{ applicationId = $app.body.id; token = $inv.body.invitationUrl.Split('/')[-1] }
}

function RunFullSession(
  [string]$candToken,
  [int[]]$qcmPicks,
  [string]$codeSource,
  [string]$qrocText,
  [bool]$finishQroc
) {
  Call POST "$base/candidate/invitations/$candToken/accept" $null $null | Out-Null
  Call POST "$base/candidate/sessions/$candToken/start" $null $null | Out-Null

  $step1 = Call POST "$base/candidate/sessions/$candToken/steps/1/start" $null $null
  $qs = $step1.body.currentStep.questions
  for ($i = 0; $i -lt 3; $i++) {
    $optId = $qs[$i].qcm.options[$qcmPicks[$i]].id
    Call PUT "$base/candidate/sessions/$candToken/steps/1/answers/$($qs[$i].questionId)" $null @{ payload = @{ selectedOptionIds = @($optId) } } | Out-Null
  }
  Call POST "$base/candidate/sessions/$candToken/steps/1/submit" $null $null | Out-Null

  $step2 = Call POST "$base/candidate/sessions/$candToken/steps/2/start" $null $null
  $codeQid = $step2.body.currentStep.questions[0].questionId
  $run = Call POST "$base/candidate/sessions/$candToken/steps/2/code-runs" $null @{
    questionId = $codeQid
    language = 'PYTHON'
    sourceCode = $codeSource
  }
  if ($run.status -ne 202) { throw "Code run rejected: $($run.raw)" }
  WaitRun $candToken 2 $run.body.runId | Out-Null
  Call POST "$base/candidate/sessions/$candToken/steps/2/submit" $null $null | Out-Null

  $step3 = Call POST "$base/candidate/sessions/$candToken/steps/3/start" $null $null
  if ($finishQroc) {
    $qrocQid = $step3.body.currentStep.questions[0].questionId
    Call PUT "$base/candidate/sessions/$candToken/steps/3/answers/$qrocQid" $null @{ payload = @{ text = $qrocText } } | Out-Null
  }
  Call POST "$base/candidate/sessions/$candToken/steps/3/submit" $null $null | Out-Null
  Call POST "$base/candidate/sessions/$candToken/complete" $null $null | Out-Null
}

Write-Output 'Preparing runner and test artifacts...'
EnsureRunnerHealthy

$bundleKey = "question-tests/wael-sum-$stamp.json"
StageBundle $bundleKey "wael-bundle-$stamp.json"

Write-Output 'Creating Wael recruiter profile...'
$email = "wael.demo.$stamp@aia.local"
$password = 'WaelDemo!2026'
$register = Call POST "$base/auth/register" $null @{ email = $email; password = $password; fullName = 'Wael Ben Salah' }
if ($register.status -ne 201) { throw "Registration failed: $($register.raw)" }

$login = Call POST "$base/auth/login" $null @{ email = $email; password = $password }
if ($login.status -ne 200) { throw "Login failed: $($login.raw)" }
$token = $login.body.accessToken
$me = Call GET "$base/me" $token $null
$orgId = $me.body.organizations[0].id

Write-Output 'Seeding skills...'
$skillJava = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Java' }).body.id
$skillSpring = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Spring Boot' }).body.id
$skillSql = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'SQL' }).body.id
$skillAlgo = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Algorithms' }).body.id
$skillApi = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'REST API Design' }).body.id
$skillTesting = (Call POST "$base/orgs/$orgId/skills" $token @{ name = 'Testing' }).body.id

function NewQcm([string]$title, [string]$statement, $skillId, [string[]]$options, [int]$correct, [string]$explanation) {
  $content = @{
    title = $title
    statement = $statement
    difficulty = 3
    durationHintSec = 300
    points = 10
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

Write-Output 'Seeding questions and publishing versions...'
$qcm1 = NewQcm 'Spring IoC responsibility' 'What is the Spring ApplicationContext primarily?' $skillSpring @(
  'An inversion-of-control bean container',
  'A relational database engine',
  'A distributed queue broker'
) 0 'It is the IoC container managing beans and dependency wiring.'

$qcm2 = NewQcm 'Average lookup complexity' 'Which data structure provides O(1) average lookup?' $skillAlgo @(
  'Balanced binary search tree',
  'Hash table',
  'Linked list'
) 1 'Hash table lookup is constant on average.'

$qcm3 = NewQcm 'Join semantics' 'Which SQL join keeps only rows that match in both tables?' $skillSql @(
  'INNER JOIN',
  'LEFT JOIN',
  'FULL OUTER JOIN'
) 0 'INNER JOIN returns only matching rows from both sides.'

$codeContent = @{
  title = 'Sum two integers'
  statement = 'Read two integers from stdin and print their sum.'
  difficulty = 2
  durationHintSec = 900
  points = 10
  skills = @(@{ skillId = $skillTesting; weight = 1 })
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
  title = 'Dependency injection concept'
  statement = 'Name the core Spring pattern that provides collaborators to a component.'
  difficulty = 2
  durationHintSec = 300
  points = 10
  skills = @(@{ skillId = $skillApi; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qrocQ = Call POST "$base/orgs/$orgId/questions" $token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$orgId/questions/$($qrocQ.body.id)/publish" $token $null | Out-Null

Write-Output 'Creating jobs and pipelines...'
$jobBackend = (Call POST "$base/orgs/$orgId/jobs" $token @{
  title = 'Senior Backend Engineer'
  description = 'Build resilient APIs and own our core data platform.'
  seniorityLevel = 'SENIOR'
  location = 'Tunis'
  stack = @('Java', 'Spring Boot', 'MySQL', 'Redis')
  salaryRange = $null
}).body

$pipeBackend = (Call POST "$base/orgs/$orgId/jobs/$($jobBackend.id)/pipelines" $token @{ name = 'Backend main pipeline'; templateId = $null }).body
$pipeBackendUrl = "$base/orgs/$orgId/jobs/$($jobBackend.id)/pipelines/$($pipeBackend.id)"
$backendSteps = @(
  @{ type = 'QCM'; title = 'Knowledge check'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcm1 }, @{ questionId = $qcm2 }, @{ questionId = $qcm3 }) } },
  @{ type = 'CODE'; title = 'Coding challenge'; durationSec = 1800; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $codeQ.body.id }) } },
  @{ type = 'QROC'; title = 'Architecture short answer'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qrocQ.body.id }) } }
)
Call PUT "$pipeBackendUrl/draft" $token @{ name = $null; steps = $backendSteps } | Out-Null
Call POST "$pipeBackendUrl/versions/1/activate" $token $null | Out-Null
Call POST "$base/orgs/$orgId/jobs/$($jobBackend.id)/status" $token @{ status = 'OPEN' } | Out-Null

$jobFrontend = (Call POST "$base/orgs/$orgId/jobs" $token @{
  title = 'Frontend Engineer'
  description = 'Build the candidate-facing Angular experience.'
  seniorityLevel = 'MID'
  location = 'Remote'
  stack = @('Angular', 'TypeScript', 'RxJS')
  salaryRange = $null
}).body

$pipeFrontend = (Call POST "$base/orgs/$orgId/jobs/$($jobFrontend.id)/pipelines" $token @{ name = 'Frontend quick pipeline'; templateId = $null }).body
$pipeFrontendUrl = "$base/orgs/$orgId/jobs/$($jobFrontend.id)/pipelines/$($pipeFrontend.id)"
$frontendSteps = @(
  @{ type = 'QCM'; title = 'Core fundamentals'; durationSec = 600; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qcm1 }, @{ questionId = $qcm2 }) } },
  @{ type = 'QROC'; title = 'Reasoning'; durationSec = 300; config = $null
     questionSelection = @{ mode = 'FIXED'; questions = @(@{ questionId = $qrocQ.body.id }) } }
)
Call PUT "$pipeFrontendUrl/draft" $token @{ name = $null; steps = $frontendSteps } | Out-Null
Call POST "$pipeFrontendUrl/versions/1/activate" $token $null | Out-Null
Call POST "$base/orgs/$orgId/jobs/$($jobFrontend.id)/status" $token @{ status = 'OPEN' } | Out-Null

$goodSource = "a, b = map(int, input().split())`nprint(a + b)"
$midSource = "a, b = map(int, input().split())`nif a == 0 or b == 0:`n    print(0)`nelse:`n    print(a + b)"
$weakSource = "a, b = map(int, input().split())`nprint(a * b)"

Write-Output 'Injecting candidate data (backend job)...'
$candA = InviteCandidate $orgId $jobBackend.id $token 'ines.belhaj' 'Ines Belhaj'
RunFullSession $candA.token @(0, 1, 0) $goodSource 'Dependency injection' $true

$candB = InviteCandidate $orgId $jobBackend.id $token 'karim.trabelsi' 'Karim Trabelsi'
RunFullSession $candB.token @(0, 1, 2) $midSource 'DI' $true

$candC = InviteCandidate $orgId $jobBackend.id $token 'mohamed.hammami' 'Mohamed Hammami'
RunFullSession $candC.token @(1, 1, 2) $weakSource 'IoC' $false

$candD = InviteCandidate $orgId $jobBackend.id $token 'noura.chebbi' 'Noura Chebbi'
RunFullSession $candD.token @(0, 1, 0) $goodSource 'Inversion of control with constructor injection' $true

$candE = InviteCandidate $orgId $jobBackend.id $token 'sami.benammar' 'Sami Ben Ammar'
Call POST "$base/candidate/invitations/$($candE.token)/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$($candE.token)/start" $null $null | Out-Null
$eStep1 = Call POST "$base/candidate/sessions/$($candE.token)/steps/1/start" $null $null
$eQ = $eStep1.body.currentStep.questions[0]
Call PUT "$base/candidate/sessions/$($candE.token)/steps/1/answers/$($eQ.questionId)" $null @{ payload = @{ selectedOptionIds = @($eQ.qcm.options[0].id) } } | Out-Null

$candF = InviteCandidate $orgId $jobBackend.id $token 'salma.jaziri' 'Salma Jaziri'
$candG = InviteCandidate $orgId $jobBackend.id $token 'walid.garbi' 'Walid Garbi'
Call POST "$base/candidate/invitations/$($candG.token)/accept" $null $null | Out-Null

$candH = InviteCandidate $orgId $jobBackend.id $token 'rihab.kallel' 'Rihab Kallel'
RunFullSession $candH.token @(0, 1, 0) $goodSource 'DI' $true

Write-Output 'Injecting candidate data (frontend job)...'
$frontA = InviteCandidate $orgId $jobFrontend.id $token 'aya.toumi' 'Aya Toumi'
$frontB = InviteCandidate $orgId $jobFrontend.id $token 'zied.ferjani' 'Zied Ferjani'
$frontC = InviteCandidate $orgId $jobFrontend.id $token 'houssem.kamoun' 'Houssem Kamoun'
$frontD = InviteCandidate $orgId $jobFrontend.id $token 'imen.guemari' 'Imen Guemari'

Call POST "$base/candidate/invitations/$($frontA.token)/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$($frontA.token)/start" $null $null | Out-Null

Write-Output 'Scoring completed applications...'
$scoreA = (Call POST "$base/orgs/$orgId/applications/$($candA.applicationId)/score" $token @{}).body
$scoreB = (Call POST "$base/orgs/$orgId/applications/$($candB.applicationId)/score" $token @{}).body
$scoreC = (Call POST "$base/orgs/$orgId/applications/$($candC.applicationId)/score" $token @{}).body
$scoreD = (Call POST "$base/orgs/$orgId/applications/$($candD.applicationId)/score" $token @{}).body
$scoreH = (Call POST "$base/orgs/$orgId/applications/$($candH.applicationId)/score" $token @{}).body

Write-Output 'Adding workspace notes and decisions...'
Call POST "$base/orgs/$orgId/applications/$($candA.applicationId)/notes" $token @{ body = 'Excellent fundamentals and very clean coding style.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candA.applicationId)/decision" $token @{ decision = 'HIRE'; reason = 'Consistent strong performance across all steps.'; expectedCurrent = 'NONE' } | Out-Null

Call POST "$base/orgs/$orgId/applications/$($candB.applicationId)/notes" $token @{ body = 'Good practical profile; hidden edge case revealed moderate risk.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candB.applicationId)/decision" $token @{ decision = 'MAYBE'; reason = 'Promising but requires deeper technical interview.'; expectedCurrent = 'NONE' } | Out-Null

Call POST "$base/orgs/$orgId/applications/$($candC.applicationId)/notes" $token @{ body = 'Core backend gaps for senior level expectations.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candC.applicationId)/decision" $token @{ decision = 'NO_HIRE'; reason = 'Insufficient technical baseline for this role.'; expectedCurrent = 'NONE' } | Out-Null

Call POST "$base/orgs/$orgId/applications/$($candD.applicationId)/notes" $token @{ body = 'Great candidate, possible team lead trajectory.' } | Out-Null
Call POST "$base/orgs/$orgId/applications/$($candH.applicationId)/notes" $token @{ body = 'Strong profile with clear communication and reliable delivery.' } | Out-Null

Write-Output ''
Write-Output '================ WAEL DEMO PROFILE READY ================'
Write-Output "Login email           : $email"
Write-Output "Password              : $password"
Write-Output "Organization ID       : $orgId"
Write-Output "Backend Job ID        : $($jobBackend.id)"
Write-Output "Frontend Job ID       : $($jobFrontend.id)"
Write-Output ''
Write-Output 'Backend candidate outcomes:'
Write-Output "  Ines Belhaj         -> COMPLETED / score $($scoreA.totals.percent)% / HIRE"
Write-Output "  Karim Trabelsi      -> COMPLETED / score $($scoreB.totals.percent)% / MAYBE"
Write-Output "  Mohamed Hammami     -> COMPLETED / score $($scoreC.totals.percent)% / NO_HIRE"
Write-Output "  Noura Chebbi        -> COMPLETED / score $($scoreD.totals.percent)%"
Write-Output "  Rihab Kallel        -> COMPLETED / score $($scoreH.totals.percent)%"
Write-Output '  Sami Ben Ammar      -> IN_PROGRESS'
Write-Output '  Salma Jaziri        -> INVITED (not accepted)'
Write-Output '  Walid Garbi         -> ACCEPTED (not started)'
Write-Output ''
Write-Output 'Frontend candidate outcomes:'
Write-Output '  Aya Toumi           -> STARTED'
Write-Output '  Zied Ferjani        -> INVITED'
Write-Output '  Houssem Kamoun      -> INVITED'
Write-Output '  Imen Guemari        -> INVITED'
Write-Output ''
Write-Output 'Demo flow:'
Write-Output '  1) Open http://localhost:4200 and login with Wael credentials.'
Write-Output '  2) Explore Jobs -> Senior Backend Engineer -> Candidates.'
Write-Output '  3) Open workspaces to show notes, decisions, evidence and scoring.'
Write-Output '  4) Open analytics dashboard to show funnel and distribution.'