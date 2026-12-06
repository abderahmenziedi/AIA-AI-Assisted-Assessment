# Live validation — Prompt 06 (candidates + applications + invitations).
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
  if ($null -ne $body) { $params['Body'] = ($body | ConvertTo-Json -Depth 12) }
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

# MySQL access (raw-token + audit checks). Degrades to SKIP without Docker.
function MySql([string]$query) {
  try {
    # Local ErrorActionPreference: under 'Stop', the mysql client's stderr
    # password warning becomes a terminating NativeCommandError.
    $ErrorActionPreference = 'Continue'
    $out = docker exec -e MYSQL_PWD=aia_local_only aia-mysql mysql -N -u aia aia -e $query 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    return $out
  } catch { return $null }
}

function NewTenant([string]$label) {
  $email = "p6-$label-$stamp@live.test"
  Call POST "$base/auth/register" $null @{ email = $email; password = 'LiveTest!2345'; fullName = "P6 $label" } | Out-Null
  $login = Call POST "$base/auth/login" $null @{ email = $email; password = 'LiveTest!2345' }
  $token = $login.body.accessToken
  $me = Call GET "$base/me" $token $null
  return @{ token = $token; orgId = $me.body.organizations[0].id }
}

function TokenOf($invitation) { return $invitation.body.invitationUrl.Split('/')[-1] }

$a = NewTenant 'orga'
$b = NewTenant 'orgb'
Check 'Two tenants provisioned' ($null -ne $a.orgId -and $null -ne $b.orgId) "A=$($a.orgId) B=$($b.orgId)"

# --- Job + active pipeline (assessment preview source) -----------------------
$job = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'Live P6 Backend Engineer'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$pipe = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines" $a.token @{ name = 'Live P6 pipeline'; templateId = $null }
$steps = @(
  @{ type = 'SCREENING'; title = 'Screening'; durationSec = 900; config = $null; questionSelection = $null },
  @{ type = 'CULTURE_FIT'; title = 'Culture fit'; durationSec = 1800; config = $null; questionSelection = $null }
)
Call PUT "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)/draft" $a.token @{ name = $null; steps = $steps } | Out-Null
$act = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/pipelines/$($pipe.body.id)/versions/1/activate" $a.token $null
Check 'Job with active pipeline ready' ($act.status -eq 200)

# --- 1/2. Candidate creation + add to job (single path) ----------------------
$app1 = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "Jane.DOE-$stamp@Example.COM"; fullName = 'Jane Doe'; phone = $null }
Check 'Recruiter adds candidate to job (application created)' ($app1.status -eq 201 -and $app1.body.status -eq 'APPLIED')
Check 'Candidate email normalized (lowercase)' ($app1.body.candidate.email -eq "jane.doe-$stamp@example.com") $app1.body.candidate.email

$dup = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "JANE.doe-$stamp@example.com"; fullName = 'Jane Again'; phone = $null }
Check 'Duplicate application rejected (409)' ($dup.status -eq 409)

$job2 = Call POST "$base/orgs/$($a.orgId)/jobs" $a.token @{ title = 'Live P6 Data Engineer'; description = $null; seniorityLevel = $null; location = $null; stack = @(); salaryRange = $null }
$app1b = Call POST "$base/orgs/$($a.orgId)/jobs/$($job2.body.id)/applications" $a.token @{ email = "jane.doe-$stamp@EXAMPLE.com"; fullName = 'Jane Renamed'; phone = $null }
Check 'Same email reuses the existing candidate (no duplicate identity)' ($app1b.status -eq 201 -and $app1b.body.candidate.id -eq $app1.body.candidate.id -and $app1b.body.candidate.fullName -eq 'Jane Doe')

# --- 3. Invitation creation + token security ---------------------------------
$inv1 = Call POST "$base/orgs/$($a.orgId)/applications/$($app1.body.id)/invitations" $a.token @{ expiresInDays = 7 }
Check 'Invitation created with one-time URL' ($inv1.status -eq 201 -and $inv1.body.invitationUrl -like '*/candidate/invitations/*')
$rawToken1 = TokenOf $inv1
Check 'Application status becomes INVITED' ((Call GET "$base/orgs/$($a.orgId)/applications/$($app1.body.id)" $a.token $null).body.status -eq 'INVITED')

$invList = Call GET "$base/orgs/$($a.orgId)/applications/$($app1.body.id)/invitations" $a.token $null
Check 'Invitation reads never re-expose the URL/token' ($invList.status -eq 200 -and $null -eq $invList.body[0].invitationUrl -and $invList.raw -notlike "*$rawToken1*")

# --- 4. Raw token is not stored (DB check) -----------------------------------
$hashes = MySql "SELECT token_hash FROM invitations;"
if ($null -eq $hashes) {
  Skip 'DB stores SHA-256 hash, never the raw token' 'docker exec unavailable in this environment'
} else {
  $hashList = @($hashes -split "`n" | Where-Object { $_ })
  $allHex = ($hashList | Where-Object { $_ -notmatch '^[0-9a-f]{64}$' }).Count -eq 0
  Check 'DB stores 64-hex SHA-256 hashes only' $allHex
  Check 'Raw token absent from database' (-not ($hashList -contains $rawToken1))
}

# --- 5. Public token resolution ------------------------------------------------
$pub = Call GET "$base/candidate/invitations/$rawToken1" $null $null
Check 'Public token resolves (no auth)' ($pub.status -eq 200 -and $pub.body.jobTitle -eq 'Live P6 Backend Engineer' -and $pub.body.candidateName -eq 'Jane Doe')
Check 'Public payload has assessment preview, no internal ids' ($pub.body.assessment.stepCount -eq 2 -and $pub.body.assessment.totalDurationSec -eq 2700 -and $pub.raw -notmatch '"id"')
$pub2 = Call GET "$base/candidate/invitations/$rawToken1" $null $null
Check 'First open is tracked (status OPENED)' ($pub2.body.status -eq 'OPENED')

$unknown = Call GET "$base/candidate/invitations/definitely-not-a-real-token-$stamp" $null $null
Check 'Unknown token yields neutral 404 (no enumeration)' ($unknown.status -eq 404)

# --- 8. Resend invalidates the previous invitation ------------------------------
$inv2 = Call POST "$base/orgs/$($a.orgId)/invitations/$($inv1.body.id)/resend" $a.token $null
$rawToken2 = TokenOf $inv2
Check 'Resend issues a fresh invitation' ($inv2.status -eq 201 -and $rawToken2 -ne $rawToken1)
$oldResolve = Call GET "$base/candidate/invitations/$rawToken1" $null $null
Check 'Previous link is dead after resend (REVOKED)' ($oldResolve.body.status -eq 'REVOKED')
$oldAccept = Call POST "$base/candidate/invitations/$rawToken1/accept" $null $null
Check 'Previous token cannot be accepted (410)' ($oldAccept.status -eq 410)

# --- 9. Acceptance ---------------------------------------------------------------
$accept = Call POST "$base/candidate/invitations/$rawToken2/accept" $null $null
Check 'Invitation acceptance works' ($accept.status -eq 200 -and $accept.body.jobTitle -eq 'Live P6 Backend Engineer')
Check 'Application becomes ACCEPTED' ((Call GET "$base/orgs/$($a.orgId)/applications/$($app1.body.id)" $a.token $null).body.status -eq 'ACCEPTED')
$again = Call POST "$base/candidate/invitations/$rawToken2/accept" $null $null
Check 'Accepted token cannot be reused (410)' ($again.status -eq 410)

# --- 7. Revocation ----------------------------------------------------------------
$app2 = Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "mark.roe-$stamp@example.com"; fullName = 'Mark Roe'; phone = $null }
$inv3 = Call POST "$base/orgs/$($a.orgId)/applications/$($app2.body.id)/invitations" $a.token $null
$rawToken3 = TokenOf $inv3
$rev = Call POST "$base/orgs/$($a.orgId)/invitations/$($inv3.body.id)/revoke" $a.token $null
Check 'Recruiter revocation' ($rev.status -eq 200 -and $rev.body.status -eq 'REVOKED')
Check 'Revoked link resolves as REVOKED' ((Call GET "$base/candidate/invitations/$rawToken3" $null $null).body.status -eq 'REVOKED')
Check 'Revoked token cannot be accepted (410)' ((Call POST "$base/candidate/invitations/$rawToken3/accept" $null $null).status -eq 410)

# --- 6. Expiration (DB-forced) -------------------------------------------------------
$inv4 = Call POST "$base/orgs/$($a.orgId)/applications/$($app2.body.id)/invitations" $a.token @{ expiresInDays = 1 }
$rawToken4 = TokenOf $inv4
$forced = MySql "UPDATE invitations SET expires_at = DATE_SUB(NOW(), INTERVAL 1 DAY) WHERE public_id = '$($inv4.body.id)';"
if ($null -eq $forced -and $null -eq (MySql "SELECT 1;")) {
  Skip 'Expired invitation fails' 'docker exec unavailable to force expiry'
} else {
  Check 'Expired link resolves as EXPIRED' ((Call GET "$base/candidate/invitations/$rawToken4" $null $null).body.status -eq 'EXPIRED')
  Check 'Expired token cannot be accepted (410)' ((Call POST "$base/candidate/invitations/$rawToken4/accept" $null $null).status -eq 410)
}

# --- 13/14. Counts, stats, list + pagination -----------------------------------------
Call POST "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications" $a.token @{ email = "lisa.low-$stamp@example.com"; fullName = 'Lisa Low'; phone = $null } | Out-Null
$counts = Call GET "$base/orgs/$($a.orgId)/applications/counts?jobIds=$($job.body.id),$($job2.body.id)" $a.token $null
$jobCount = ($counts.body | Where-Object { $_.jobId -eq $job.body.id }).count
Check 'Job workspace candidate count is real' ($counts.status -eq 200 -and $jobCount -eq 3) "count=$jobCount"

$stats = Call GET "$base/orgs/$($a.orgId)/candidates/stats" $a.token $null
Check 'Overview stats are real numbers' ($stats.status -eq 200 -and $stats.body.candidates -eq 3 -and $stats.body.acceptedApplications -eq 1)

$paged = Call GET "$base/orgs/$($a.orgId)/candidates?size=2&page=0" $a.token $null
$paged2 = Call GET "$base/orgs/$($a.orgId)/candidates?size=2&page=1" $a.token $null
Check 'Candidate pagination works' ($paged.body.items.Count -eq 2 -and $paged.body.totalItems -eq 3 -and $paged.body.totalPages -eq 2 -and $paged2.body.items.Count -eq 1)

$search = Call GET "$base/orgs/$($a.orgId)/candidates?q=JANE" $a.token $null
Check 'Case-insensitive candidate search' ($search.body.items.Count -eq 1 -and $search.body.items[0].fullName -eq 'Jane Doe')

$jobList = Call GET "$base/orgs/$($a.orgId)/jobs/$($job.body.id)/applications?status=ACCEPTED" $a.token $null
Check 'Job candidate list filters by status' ($jobList.body.items.Count -eq 1 -and $jobList.body.items[0].candidate.fullName -eq 'Jane Doe')

# --- 10/11. Cross-tenant + unauthorized ------------------------------------------------
$cross = Call GET "$base/orgs/$($a.orgId)/candidates" $b.token $null
Check 'Cross-tenant candidate list denied (403)' ($cross.status -eq 403)
$idor = Call GET "$base/orgs/$($b.orgId)/candidates/$($app1.body.candidate.id)" $b.token $null
Check 'Foreign candidate invisible in own org (404)' ($idor.status -eq 404)
$idorApp = Call GET "$base/orgs/$($b.orgId)/applications/$($app1.body.id)" $b.token $null
Check 'Foreign application invisible (404)' ($idorApp.status -eq 404)
$idorRevoke = Call POST "$base/orgs/$($b.orgId)/invitations/$($inv3.body.id)/revoke" $b.token $null
Check 'Foreign invitation cannot be revoked (404)' ($idorRevoke.status -eq 404)
$anon = Call GET "$base/orgs/$($a.orgId)/candidates" $null $null
Check 'Unauthenticated recruiter API denied (401)' ($anon.status -eq 401)

# --- 12. Audit events (DB check) ---------------------------------------------------------
$audit = MySql "SELECT action, COUNT(*) FROM audit_logs WHERE action LIKE 'CANDIDATE%' OR action LIKE 'APPLICATION%' OR action LIKE 'INVITATION%' GROUP BY action;"
if ($null -eq $audit) {
  Skip 'Audit events recorded' 'docker exec unavailable'
} else {
  $auditText = $audit -join ' '
  $required = @('CANDIDATE_CREATED', 'APPLICATION_CREATED', 'INVITATION_CREATED', 'INVITATION_RESENT', 'INVITATION_REVOKED', 'INVITATION_ACCEPTED', 'INVITATION_OPENED')
  $missing = @($required | Where-Object { $auditText -notlike "*$_*" })
  Check 'Audit events recorded' ($missing.Count -eq 0) "missing: $($missing -join ',')"
}

# --- Rate limiting (last: exhausts this IP's accept budget) --------------------------------
$got429 = $false
for ($i = 0; $i -lt 25 -and -not $got429; $i++) {
  $probe = Call POST "$base/candidate/invitations/bogus-token-$i/accept" $null $null
  if ($probe.status -eq 429) { $got429 = $true }
}
Check 'Public acceptance is rate limited (429)' $got429

$results | ForEach-Object { Write-Output $_ }
$failed = ($results | Where-Object { $_ -like '`[FAIL`]*' }).Count
Write-Output "----"
Write-Output "TOTAL: $($results.Count) checks, $failed failed"
