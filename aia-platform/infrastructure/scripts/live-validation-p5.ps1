# Live validation — Prompt 05 (question bank + skills + binding).
# Runs against the local backend (real MySQL/Redis/RabbitMQ/MinIO).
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
  if ($null -ne $body) { $params['Body'] = ($body | ConvertTo-Json -Depth 12) }
  try {
    $response = Invoke-WebRequest @params
    return @{ status = [int]$response.StatusCode; body = ($response.Content | ConvertFrom-Json) }
  } catch {
    $status = [int]$_.Exception.Response.StatusCode
    $content = $null
    try {
      $stream = $_.Exception.Response.GetResponseStream()
      $reader = New-Object System.IO.StreamReader($stream)
      $content = $reader.ReadToEnd() | ConvertFrom-Json
    } catch {}
    return @{ status = $status; body = $content }
  }
}

function NewTenant([string]$label) {
  $email = "p5-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P5 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $token = $login.body.accessToken
  $me = Call GET "$base/me" $token $null
  return @{ token = $token; orgId = $me.body.organizations[0].id }
}

$a = NewTenant 'orga'
$b = NewTenant 'orgb'
Check 'Two tenants provisioned' ($null -ne $a.orgId -and $null -ne $b.orgId) "A=$($a.orgId) B=$($b.orgId)"

# --- Skills ---------------------------------------------------------------
$skill = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = 'Java Live'; category = 'Backend'; description = $null }
Check 'Skill creation' ($skill.status -eq 201 -and $skill.body.slug -eq 'java-live')
$dup = Call POST "$base/orgs/$($a.orgId)/skills" $a.token @{ name = 'JAVA live'; category = $null; description = $null }
Check 'Duplicate skill rejected (slug uniqueness)' ($dup.status -eq 409)

# --- Question creation ------------------------------------------------------
$content = @{
  title = 'Dependency injection basics'
  statement = 'Which technique implements dependency injection in Spring?'
  difficulty = 2
  durationHintSec = 300
  points = 10
  skills = @(@{ skillId = $skill.body.id; weight = 1 })
  qcm = @{
    mode = 'SINGLE'
    options = @(@{ text = 'Constructor injection' }, @{ text = 'Global variables' })
    correctOptions = @(0)
    explanation = 'Constructor injection is the canonical approach.'
  }
}
$q = Call POST "$base/orgs/$($a.orgId)/questions" $a.token @{ type = 'QCM'; antiCheatLevel = 'HIGH'; tags = @('java-live', 'spring'); content = $content }
Check 'QCM question created as draft v1' ($q.status -eq 201 -and $q.body.draftVersionNo -eq 1 -and $q.body.lifecycle -eq 'DRAFT')
$qid = $q.body.id

# --- Publish + immutability --------------------------------------------------
$pub = Call POST "$base/orgs/$($a.orgId)/questions/$qid/publish" $a.token $null
Check 'Publishing: v1 published, head ACTIVE' ($pub.status -eq 200 -and $pub.body.currentVersionNo -eq 1 -and $pub.body.lifecycle -eq 'ACTIVE')
$mut = Call PATCH "$base/orgs/$($a.orgId)/questions/$qid/versions/1" $a.token @{ content = $content }
Check 'Published version immutable (PATCH v1 -> 409)' ($mut.status -eq 409)

# --- New draft + history preservation -----------------------------------------
$v2 = Call POST "$base/orgs/$($a.orgId)/questions/$qid/versions" $a.token $null
Check 'Editing published content creates draft v2' ($v2.status -eq 201 -and $v2.body.draftVersionNo -eq 2)
$content2 = $content.Clone(); $content2['title'] = 'Dependency injection basics (v2)'
$edit = Call PATCH "$base/orgs/$($a.orgId)/questions/$qid/versions/2" $a.token @{ content = $content2 }
Check 'Draft v2 editable' ($edit.status -eq 200 -and $edit.body.title -like '*v2*')
$v1 = Call GET "$base/orgs/$($a.orgId)/questions/$qid/versions/1" $a.token $null
Check 'Historical v1 content preserved' ($v1.status -eq 200 -and $v1.body.title -eq 'Dependency injection basics')

# --- Search & filters -----------------------------------------------------------
$found = Call GET "$base/orgs/$($a.orgId)/questions?type=QCM&difficulty=2&tag=java-live&q=dependency" $a.token $null
Check 'Filtered search finds the question' ($found.status -eq 200 -and $found.body.items.Count -eq 1 -and $found.body.items[0].id -eq $qid)
$none = Call GET "$base/orgs/$($a.orgId)/questions?type=CODE" $a.token $null
Check 'Type filter excludes non-matching types' ($none.status -eq 200 -and $none.body.items.Count -eq 0)

# --- Pipeline binding + version pinning --------------------------------------------
$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'Live P5 Job'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'Live P5 pipeline'; templateId = $null }
$steps = @(@{
  type = 'QCM'; title = 'MCQ round'; durationSec = 1800; config = $null
  questionSelection = @{ mode = 'FIXED'; poolSize = $null; questions = @(@{ questionId = $qid; versionNo = $null }) }
})
$draft = Call PUT "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)/draft" $a.token @{ name = $null; steps = $steps }
$bound = $draft.body.draft.steps[0].questionSelection.questions[0]
Check 'Binding pins current published version (v1)' ($draft.status -eq 200 -and $bound.versionNo -eq 1)

# Publish v2 — the pinned binding must not move.
Call POST "$base/orgs/$($a.orgId)/questions/$qid/versions/2/publish" $a.token $null | Out-Null
$after = Call GET "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token $null
$stillBound = $after.body[0].draft.steps[0].questionSelection.questions[0]
Check 'Pin survives publishing v2 (still v1)' ($stillBound.versionNo -eq 1)

$act = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)/versions/1/activate" $a.token $null
$activeBound = $act.body.active.steps[0].questionSelection.questions[0]
Check 'Active pipeline serves the pinned v1' ($act.status -eq 200 -and $activeBound.versionNo -eq 1)

# --- Security: cross-tenant, IDOR, unauthenticated -----------------------------------
$cross = Call GET "$base/orgs/$($a.orgId)/questions" $b.token $null
Check 'Cross-tenant list denied (403)' ($cross.status -eq 403)
$idor = Call GET "$base/orgs/$($b.orgId)/questions/$qid" $b.token $null
Check 'Foreign question id yields 404 in own org (IDOR)' ($idor.status -eq 404)
$bJob = Call POST "$base/orgs/$($b.orgId)/jobs" $b.token @{ title = 'B job'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$bPipe = Call POST "$base/orgs/$($b.orgId)/jobs/$($bJob.body.id)/pipelines" $b.token @{ name = 'B pipeline'; templateId = $null }
$steal = Call PUT "$base/orgs/$($b.orgId)/jobs/$($bJob.body.id)/pipelines/$($bPipe.body.id)/draft" $b.token @{ name = $null; steps = $steps }
Check 'Binding a foreign question is rejected' ($steal.status -in 404, 422) "status=$($steal.status)"
$anon = Call GET "$base/orgs/$($a.orgId)/questions" $null $null
Check 'Unauthenticated access denied (401)' ($anon.status -eq 401)

# --- Archive gate ----------------------------------------------------------------------
$arch = Call POST "$base/orgs/$($a.orgId)/questions/$qid/archive" $a.token $null
Check 'Question archive' ($arch.status -eq 200 -and $arch.body.lifecycle -eq 'ARCHIVED')
$bindArchived = Call PUT "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)/draft" $a.token @{ name = $null; steps = $steps }
Check 'Archived question cannot be newly bound' ($bindArchived.status -in 404, 422) "status=$($bindArchived.status)"
Call POST "$base/orgs/$($a.orgId)/questions/$qid/restore" $a.token $null | Out-Null

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
