# Creates ONE demo candidate whose QROC answer awaits manual review
# (MANUAL_REVIEW_REQUIRED) so the AI review-suggestion flow (P12) can be
# demonstrated. Complements demo-aia-e2e.ps1; safe to rerun (new candidate
# each run). Requires the Docker stack + runner profile up.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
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

# Recruiter login (demo organization created by demo-aia-e2e.ps1).
$email = 'sarah.martin-100046@demo.aia'
$password = 'Demo!23456'
$login = Call POST "$base/auth/login" $null @{ email = $email; password = $password }
if ($login.status -ne 200) { throw "Recruiter login failed - run demo-aia-e2e.ps1 first. $($login.raw)" }
$token = $login.body.accessToken
$orgId = (Call GET "$base/me" $token $null).body.organizations[0].id
$jobId = '01M0W2DH0PKV7VD9HBPNGJG700' # Senior Backend Engineer (demo job)

# Invite the candidate.
$app = Call POST "$base/orgs/$orgId/jobs/$jobId/applications" $token @{ email = "nadia.karim-$stamp@demo.aia"; fullName = 'Nadia Karim'; phone = $null }
$inv = Call POST "$base/orgs/$orgId/applications/$($app.body.id)/invitations" $token @{ expiresInDays = 7 }
$t = $inv.body.invitationUrl.Split('/')[-1]
Write-Output "Candidate: Nadia Karim (application $($app.body.id))"

# Full session: strong QCM + code, QROC answered approximately.
Call POST "$base/candidate/invitations/$t/accept" $null $null | Out-Null
Call POST "$base/candidate/sessions/$t/start" $null $null | Out-Null

$step1 = Call POST "$base/candidate/sessions/$t/steps/1/start" $null $null
$qs = $step1.body.currentStep.questions
$picks = @(0, 1, 0)
for ($i = 0; $i -lt 3; $i++) {
  $optId = $qs[$i].qcm.options[$picks[$i]].id
  Call PUT "$base/candidate/sessions/$t/steps/1/answers/$($qs[$i].questionId)" $null @{ payload = @{ selectedOptionIds = @($optId) } } | Out-Null
}
Call POST "$base/candidate/sessions/$t/steps/1/submit" $null $null | Out-Null
Write-Output 'Step 1 (QCM) submitted'

$step2 = Call POST "$base/candidate/sessions/$t/steps/2/start" $null $null
$codeQid = $step2.body.currentStep.questions[0].questionId
$source = "a, b = map(int, input().split())`nprint(a + b)"
$run = Call POST "$base/candidate/sessions/$t/steps/2/code-runs" $null @{ questionId = $codeQid; language = 'PYTHON'; sourceCode = $source }
if ($run.status -ne 202) { throw "Code run rejected: $($run.raw)" }
WaitRun $t 2 $run.body.runId | Out-Null
Call POST "$base/candidate/sessions/$t/steps/2/submit" $null $null | Out-Null
Write-Output 'Step 2 (CODE) submitted'

$step3 = Call POST "$base/candidate/sessions/$t/steps/3/start" $null $null
$qrocQid = $step3.body.currentStep.questions[0].questionId
# Close but not the exact expected answer ("Dependency injection").
Call PUT "$base/candidate/sessions/$t/steps/3/answers/$qrocQid" $null @{ payload = @{ text = 'Injecting dependencies through the constructor instead of building them inside the class' } } | Out-Null
Call POST "$base/candidate/sessions/$t/steps/3/submit" $null $null | Out-Null
Call POST "$base/candidate/sessions/$t/complete" $null $null | Out-Null
Write-Output 'Step 3 (QROC) submitted, session completed'

$score = (Call POST "$base/orgs/$orgId/applications/$($app.body.id)/score" $token @{}).body
Write-Output ("Score: {0}% state={1}" -f $score.totals.percent, $score.state)
if ($score.state -ne 'MANUAL_REVIEW_REQUIRED') { Write-Output "WARNING: expected MANUAL_REVIEW_REQUIRED, got $($score.state)" }
Write-Output "Workspace: http://localhost:4200/recruiter/applications/$($app.body.id)"
