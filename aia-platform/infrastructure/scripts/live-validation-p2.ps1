# Live end-to-end validation of the Job/Pipeline API against the running
# backend + real Docker infrastructure. Prints PASS/FAIL per check.
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$stamp = Get-Date -Format 'HHmmssfff'
$script:failures = 0

function Check($name, $condition) {
  if ($condition) { Write-Output "PASS  $name" }
  else { Write-Output "FAIL  $name"; $script:failures++ }
}

function Call($method, $url, $token, $body) {
  $headers = @{}
  if ($token) { $headers['Authorization'] = "Bearer $token" }
  try {
    $response = Invoke-WebRequest -Method $method -Uri $url -Headers $headers `
      -ContentType 'application/json' -Body $body -UseBasicParsing
    return @{ status = [int]$response.StatusCode; body = $response.Content }
  } catch {
    $result = $_.Exception.Response
    return @{ status = [int]$result.StatusCode; body = (New-Object System.IO.StreamReader($result.GetResponseStream())).ReadToEnd() }
  }
}

# --- Two tenants ---
$regA = Call POST "$base/auth/register" $null (@{ email = "live04a$stamp@example.com"; password = 'Str0ngPassw0rd!'; fullName = 'Live A' } | ConvertTo-Json)
$tokenA = ($regA.body | ConvertFrom-Json).accessToken
$orgA = ((Call GET "$base/me" $tokenA $null).body | ConvertFrom-Json).organizations[0].id
$regB = Call POST "$base/auth/register" $null (@{ email = "live04b$stamp@example.com"; password = 'Str0ngPassw0rd!'; fullName = 'Live B' } | ConvertTo-Json)
$tokenB = ($regB.body | ConvertFrom-Json).accessToken
$orgB = ((Call GET "$base/me" $tokenB $null).body | ConvertFrom-Json).organizations[0].id
Check 'two tenants registered' ($tokenA -and $tokenB -and $orgA -and $orgB)

# --- Jobs ---
$r = Call GET "$base/orgs/$orgA/jobs" $null $null
Check 'unauthenticated job list -> 401' ($r.status -eq 401)

$r = Call POST "$base/orgs/$orgA/jobs" $tokenA (@{ title = 'Live Backend Engineer'; seniorityLevel = 'SENIOR'; stack = @('Java','Spring'); salaryRange = @{ min = 50000; max = 70000; currency = 'EUR'; period = 'YEAR' } } | ConvertTo-Json)
$job = $r.body | ConvertFrom-Json
Check 'create job -> 201' ($r.status -eq 201 -and $job.status -eq 'DRAFT')

$r = Call GET "$base/orgs/$orgA/jobs?q=live+backend&status=DRAFT&sort=createdAt&direction=desc" $tokenA $null
$page = $r.body | ConvertFrom-Json
Check 'list + search + filter -> job found' ($r.status -eq 200 -and $page.totalItems -ge 1)

$r = Call PATCH "$base/orgs/$orgA/jobs/$($job.id)" $tokenA (@{ title = 'Live Backend Engineer (updated)'; description = 'desc'; seniorityLevel = 'SENIOR'; stack = @('Java'); salaryRange = $null; location = $null } | ConvertTo-Json)
Check 'update job -> 200' ($r.status -eq 200 -and ($r.body | ConvertFrom-Json).title.EndsWith('(updated)'))

$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/status" $tokenA (@{ status = 'OPEN' } | ConvertTo-Json)
Check 'DRAFT -> OPEN allowed' ($r.status -eq 200)
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/status" $tokenA (@{ status = 'DRAFT' } | ConvertTo-Json)
Check 'OPEN -> DRAFT rejected 409' ($r.status -eq 409 -and $r.body -match 'INVALID_STATUS_TRANSITION')

# --- Pipeline lifecycle ---
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/pipelines" $tokenA (@{ name = 'Live flow' } | ConvertTo-Json)
$pipe = $r.body | ConvertFrom-Json
Check 'create pipeline -> 201 with draft v1' ($r.status -eq 201 -and $pipe.draftVersionNo -eq 1)

$steps = @{ steps = @(
  @{ type = 'SCREENING'; title = 'Screening call'; durationSec = 900 },
  @{ type = 'CODE'; title = 'Take-home'; durationSec = 5400 }
) } | ConvertTo-Json -Depth 5
$r = Call PUT "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/draft" $tokenA $steps
Check 'save draft with 2 steps' ($r.status -eq 200 -and ($r.body | ConvertFrom-Json).draft.steps.Count -eq 2)

$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/versions/1/activate" $tokenA $null
$activated = $r.body | ConvertFrom-Json
Check 'activate v1 -> active, no draft' ($r.status -eq 200 -and $activated.activeVersionNo -eq 1 -and -not $activated.draftVersionNo)

$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/versions/1/activate" $tokenA $null
Check 're-activating published v1 rejected' ($r.status -ge 400)

$r = Call PUT "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/draft" $tokenA $steps
$afterEdit = $r.body | ConvertFrom-Json
Check 'editing active pipeline creates draft v2' ($r.status -eq 200 -and $afterEdit.draftVersionNo -eq 2 -and $afterEdit.activeVersionNo -eq 1)

$r = Call GET "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/versions/1" $tokenA $null
$v1 = $r.body | ConvertFrom-Json
Check 'historical v1 readable, still PUBLISHED, 2 steps' ($r.status -eq 200 -and $v1.status -eq 'PUBLISHED' -and $v1.steps.Count -eq 2)

$empty = @{ steps = @() } | ConvertTo-Json
$r = Call PUT "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/draft" $tokenA $empty
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/versions/2/activate" $tokenA $null
Check 'activating empty draft rejected 422' ($r.status -eq 422 -and $r.body -match 'PIPELINE_NOT_ACTIVATABLE')

$r = Call DELETE "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)/draft" $tokenA $null
Check 'discard draft' ($r.status -eq 200 -or $r.status -eq 204)
$r = Call GET "$base/orgs/$orgA/jobs/$($job.id)/pipelines/$($pipe.id)" $tokenA $null
$head = $r.body | ConvertFrom-Json
Check 'active v1 untouched after discard' ($head.activeVersionNo -eq 1 -and -not $head.draftVersionNo)

# --- Templates ---
$r = Call POST "$base/orgs/$orgA/pipeline-templates" $tokenA (@{ name = 'Live template'; pipelineId = $pipe.id; versionNo = 1 } | ConvertTo-Json)
Check 'save pipeline as template' ($r.status -eq 201 -and ($r.body | ConvertFrom-Json).stepCount -eq 2)

# --- Security ---
$r = Call GET "$base/orgs/$orgA/jobs" $tokenB $null
Check 'cross-tenant list (B in org A) -> 403' ($r.status -eq 403)
$r = Call GET "$base/orgs/$orgB/jobs/$($job.id)" $tokenB $null
Check "IDOR (A's job id in B's org) -> 404" ($r.status -eq 404)
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/status" $tokenB (@{ status = 'CLOSED' } | ConvertTo-Json)
Check 'cross-tenant mutation -> 403' ($r.status -eq 403)

# --- Archive rules ---
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/archive" $tokenA $null
Check 'archiving OPEN job rejected' ($r.status -ge 400)
$null = Call POST "$base/orgs/$orgA/jobs/$($job.id)/status" $tokenA (@{ status = 'CLOSED' } | ConvertTo-Json)
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/archive" $tokenA $null
Check 'archiving CLOSED job -> ok' ($r.status -eq 200)
$r = Call PATCH "$base/orgs/$orgA/jobs/$($job.id)" $tokenA (@{ title = 'Should not work'; description = $null; seniorityLevel = $null; stack = @(); salaryRange = $null; location = $null } | ConvertTo-Json)
Check 'editing archived job rejected 409' ($r.status -eq 409 -and $r.body -match 'JOB_ARCHIVED')
$r = Call POST "$base/orgs/$orgA/jobs/$($job.id)/restore" $tokenA $null
Check 'restore keeps previous status' ($r.status -eq 200 -and ($r.body | ConvertFrom-Json).status -eq 'CLOSED')

Write-Output ''
if ($script:failures -eq 0) { Write-Output 'ALL LIVE CHECKS PASSED' } else { Write-Output "$($script:failures) CHECK(S) FAILED" }
