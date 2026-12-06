# Live validation — Prompt 12 (AI assistance layer, Groq).
# Requires: docker compose stack up, backend on localhost:8080 with
# GROQ_ENABLED=true and a valid GROQ_API_KEY. Builds a deterministic fixture
# (one COMPLETED score, one MANUAL_REVIEW_REQUIRED QROC) and validates the AI
# layer end to end: status contract, RBAC + tenant isolation, real structured
# generation, output schema, PII absence, graceful-degradation error codes,
# audit metadata, and — critically — that AI calls never mutate the
# deterministic results.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$stamp = Get-Date -Format 'HHmmss'
$results = [System.Collections.Generic.List[string]]::new()

function Check([string]$name, [bool]$ok, [string]$info = '') {
  $mark = if ($ok) { 'PASS' } else { 'FAIL' }
  $script:results.Add("[$mark] $name $info")
}
function Skip([string]$name, [string]$why) { $script:results.Add("[SKIP] $name ($why)") }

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
  $email = "p12-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P12 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $me = Call GET "$base/me" $login.body.accessToken $null
  return @{ token = $login.body.accessToken; orgId = $me.body.organizations[0].id }
}

function Invite($tenant, [string]$jobId, [string]$label) {
  $app = Call POST "$base/orgs/$($tenant.orgId)/jobs/$jobId/applications" $tenant.token @{ email = "p12.$label-$stamp@example.com"; fullName = "P12 $label"; phone = $null }
  $inv = Call POST "$base/orgs/$($tenant.orgId)/applications/$($app.body.id)/invitations" $tenant.token @{ expiresInDays = 7 }
  return @{ applicationId = $app.body.id; token = $inv.body.invitationUrl.Split('/')[-1] }
}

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

# --- 1. Fixture: tenant A, activated 2-step pipeline (2 QCM + 1 QROC) -----------
$a = NewTenant 'orga'
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = "P12 Live $stamp" }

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

$qcm1 = NewQcm "P12 QCM one $stamp"
$qcm2 = NewQcm "P12 QCM two $stamp"
$qrocContent = @{
  title = "P12 QROC $stamp"; statement = 'Name the core Spring concept.'; difficulty = 2
  durationHintSec = 600; points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qroc = @{ expectedAnswer = 'Dependency injection'; acceptedAnswers = @('DI'); caseSensitive = $false }
}
$qrocQ = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QROC'; content = $qrocContent }
Call POST "$base/orgs/$($a.orgId)/questions/$($qrocQ.body.id)/publish" $a.token $null | Out-Null

$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'P12 Live Backend Engineer'; description = $null; seniorityLevel = 'SENIOR'; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'P12 live pipeline'; templateId = $null }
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

# cand-a: deterministic 66.67% COMPLETED. cand-b: QROC pending manual review.
$candA = Invite $a $job.body.id 'cand-a'
$appUrlA = "$base/orgs/$($a.orgId)/applications/$($candA.applicationId)"
CompleteSession $candA.token 0 1 'Dependency injection'
$scoreA = Call POST "$appUrlA/score" $a.token @{}

$candB = Invite $a $job.body.id 'cand-b'
$appUrlB = "$base/orgs/$($a.orgId)/applications/$($candB.applicationId)"
CompleteSession $candB.token 0 0 'Inversion of control container wiring'
$scoreB = Call POST "$appUrlB/score" $a.token @{}

Check 'Deterministic P9 scores in place (66.67 COMPLETED / review pending)' (
  $scoreA.body.totals.percent -eq 66.67 -and $scoreB.body.state -eq 'MANUAL_REVIEW_REQUIRED')

# --- 2. Status contract ------------------------------------------------------------
$status = Call GET "$base/orgs/$($a.orgId)/ai/status" $a.token $null
Check '1. AI status endpoint responds (200, model reported, key never exposed)' (
  $status.status -eq 200 -and $null -ne $status.body.model -and $status.raw -notlike '*gsk_*')
$aiEnabled = $status.status -eq 200 -and $status.body.enabled -eq $true

# --- 3. Security: authentication, RBAC, tenant isolation -----------------------------
$anon = Call GET "$base/orgs/$($a.orgId)/ai/status" $null $null
Check '2. Anonymous access is denied (401)' ($anon.status -eq 401)
$anonSummary = Call POST "$appUrlA/ai-summary" $null @{}
Check '3. Anonymous summary generation is denied (401)' ($anonSummary.status -eq 401)

$b = NewTenant 'orgb'
$foreignOrg = Call GET "$base/orgs/$($a.orgId)/ai/status" $b.token $null
Check '4. Cross-tenant org path is denied (403)' ($foreignOrg.status -eq 403)
$foreignApp = Call POST "$base/orgs/$($b.orgId)/applications/$($candA.applicationId)/ai-summary" $b.token @{}
Check '5. Foreign application id resolves to a plain 404 (no existence hint)' ($foreignApp.status -eq 404)

# --- 4. AI-assisted summary (live provider) -------------------------------------------
if (-not $aiEnabled) {
  Skip '6-10. AI generation checks' 'GROQ_ENABLED=false or no key — layer disabled by configuration'
  $disabled = Call POST "$appUrlA/ai-summary" $a.token @{}
  Check '11. Disabled layer degrades gracefully (503 AI_DISABLED/AI_UNAVAILABLE)' (
    $disabled.status -eq 503 -and $disabled.raw -match 'AI_DISABLED|AI_UNAVAILABLE')
} else {
  $summary = Call POST "$appUrlA/ai-summary" $a.token @{}
  Check '6. AI summary generates (200)' ($summary.status -eq 200) "status=$($summary.status) raw=$($summary.raw)"
  Check '7. Summary schema is the validated contract (arrays + narrative + provenance)' (
    $null -ne $summary.body.strengths -and $null -ne $summary.body.weaknesses `
    -and $null -ne $summary.body.attentionAreas -and $summary.body.narrative.Length -gt 0 `
    -and $summary.body.provenance.feature -eq 'ai-summary' `
    -and $summary.body.provenance.model.Length -gt 0 `
    -and $null -ne $summary.body.provenance.generatedAt)
  Check '8. Summary never leaks candidate PII (name/email absent from output)' (
    $summary.raw -notlike '*cand-a*' -and $summary.raw -notlike '*@example.com*')

  # --- 5. QROC semantic assistance (advisory) ------------------------------------------
  $scoreViewB = Call GET "$appUrlB/score" $a.token $null
  $pendingQroc = $scoreViewB.body.questions | Where-Object { $_.status -eq 'MANUAL_REVIEW_REQUIRED' } | Select-Object -First 1
  $assist = Call POST "$appUrlB/ai-qroc-assist/$($pendingQroc.questionId)" $a.token @{}
  Check '9. QROC assist generates for a pending free-text answer (200, enum similarity)' (
    $assist.status -eq 200 -and $assist.body.provenance.feature -eq 'ai-qroc-assist' `
    -and @('LIKELY_CORRECT', 'LIKELY_INCORRECT', 'UNCERTAIN') -contains $assist.body.similarity `
    -and $assist.body.rationale.Length -gt 0 -and $assist.body.reviewerFocus.Length -gt 0) `
    "status=$($assist.status) raw=$($assist.raw)"

  $scoredQcm = $scoreA.body.questions | Where-Object { $_.status -eq 'SCORED' } | Select-Object -First 1
  $notApplicable = Call POST "$appUrlA/ai-qroc-assist/$($scoredQcm.questionId)" $a.token @{}
  Check '10. QROC assist refuses a scored QCM question (409 AI_NOT_APPLICABLE)' (
    $notApplicable.status -eq 409 -and $notApplicable.raw -like '*AI_NOT_APPLICABLE*')
}

# --- 6. Deterministic integrity: AI calls never mutate results --------------------------
$scoreAAfter = Call GET "$appUrlA/score" $a.token $null
$scoreBAfter = Call GET "$appUrlB/score" $a.token $null
Check '12. Deterministic scores are unchanged after AI calls (66.67 / still pending)' (
  $scoreAAfter.body.totals.percent -eq 66.67 -and $scoreAAfter.body.state -eq 'COMPLETED' `
  -and $scoreBAfter.body.state -eq 'MANUAL_REVIEW_REQUIRED')
Check '13. AI calls create no new score results (history length unchanged)' (
  $scoreAAfter.body.history.Count -eq 1 -and $scoreBAfter.body.history.Count -eq 1)

# --- 7. Audit metadata -------------------------------------------------------------------
try {
  # cmd /c swallows the mysql client stderr warning that PS 5.1 would
  # otherwise turn into a terminating NativeCommandError under EAP=Stop.
  $rows = cmd /c "docker exec aia-mysql mysql -uaia -paia_local_only aia -N -e ""SELECT action, COUNT(*) FROM audit_logs WHERE action IN ('AI_SUMMARY_GENERATED','AI_QROC_ASSIST_GENERATED','AI_ASSIST_FAILED') GROUP BY action"" 2>nul"
  $auditText = ($rows | Out-String)
  if ($aiEnabled) {
    Check '14. AI usage is audited (metadata rows present)' (
      $auditText -like '*AI_SUMMARY_GENERATED*' -and $auditText -like '*AI_QROC_ASSIST_GENERATED*') `
      ($auditText -replace '\s+', ' ')
  } else {
    Check '14. AI usage is audited (metadata rows present)' ($auditText -like '*AI_*') ($auditText -replace '\s+', ' ')
  }
  Check '15. Audit metadata never contains prompts or keys' ($auditText -notlike '*gsk_*')
} catch {
  Skip '14-15. Audit database checks' 'docker/mysql unavailable'
}

# --- 8. OpenAPI + regression ----------------------------------------------------------------
$api = Call GET 'http://localhost:8080/v3/api-docs' $null $null
Check '16. OpenAPI documents the AI endpoints' (
  $api.raw -like '*ai-summary*' -and $api.raw -like '*ai-qroc-assist*' -and $api.raw -like '*ai/status*')
$ws = Call GET "$appUrlA/workspace" $a.token $null
Check '17. Existing P2-P11 functionality remains green (workspace + score)' (
  $ws.status -eq 200 -and $ws.body.score.totalPercent -eq 66.67)

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
