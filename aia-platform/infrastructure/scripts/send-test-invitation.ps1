<#
.SYNOPSIS
    Creates (or reuses) a candidate application for a given email address and
    dispatches a real invitation e-mail through the configured SMTP provider.

.DESCRIPTION
    This is the end-to-end proof that the mail layer works. Creating a skill, a
    question or a job only exercises the database; sending an invitation is the
    one operation that goes all the way through SmtpInvitationNotifier and the
    JavaMailSender built from MailProperties. If the SMTP credentials are wrong
    the API still returns 201 -- the failure is only visible in the backend log,
    which this script prints at the end.

    The recipient address is posted verbatim, so pointing -To at your own inbox
    is the quickest way to confirm delivery.

.PARAMETER To
    Recipient e-mail address for the test invitation.

.PARAMETER JobTitle
    Wildcard matched against the job title. Defaults to the first OPEN job.

.EXAMPLE
    .\send-test-invitation.ps1 -To yahiahwewi@gmail.com

.EXAMPLE
    .\send-test-invitation.ps1 -To me@example.com -JobTitle 'Backend*'
#>
[CmdletBinding()]
param(
    [string] $ApiBase       = 'https://20.19.210.49.nip.io/api/v1',
    [string] $Email         = 'wael.demo@aia.local',
    [string] $Password      = 'WaelDemo!2026',
    [Parameter(Mandatory = $true)][string] $To,
    [string] $FullName      = 'Invitation Test',
    [string] $JobTitle      = '*',
    [int]    $ExpiresInDays = 7,
    [string] $SshHost       = 'azureuser@20.19.210.49',
    [switch] $NoLogs
)

$ErrorActionPreference = 'Continue'
$ProgressPreference    = 'SilentlyContinue'

function Write-Step { param($m) Write-Host "`n>>> $m" -ForegroundColor Cyan }
function Write-Ok   { param($m) Write-Host "    ok   $m" -ForegroundColor Green }
function Write-Info { param($m) Write-Host "    ..   $m" -ForegroundColor DarkGray }
function Write-Fail { param($m) Write-Host "    FAIL $m" -ForegroundColor Red }

function Invoke-Api {
    param([string] $Method, [string] $Path, [object] $Body, [hashtable] $Headers)
    $a = @{ Uri = "$ApiBase$Path"; Method = $Method; TimeoutSec = 60; UseBasicParsing = $true }
    if ($Headers) { $a.Headers = $Headers }
    if ($null -ne $Body) {
        # PowerShell 5.1 serialises a string body as ISO-8859-1 unless the content
        # type names a charset. Any accented character (this is a French-language
        # product) then reaches the API as a mangled byte and the JSON parser
        # rejects the whole request with 400 MALFORMED_REQUEST. Encoding the body
        # to UTF-8 bytes explicitly is the only reliable fix.
        $json = $Body | ConvertTo-Json -Depth 12 -Compress
        $a.ContentType = 'application/json; charset=utf-8'
        $a.Body = [Text.Encoding]::UTF8.GetBytes($json)
    }
    try {
        $r = Invoke-WebRequest @a
        return @{ ok = $true; status = $r.StatusCode; data = ($r.Content | ConvertFrom-Json) }
    } catch {
        $s = $_.Exception.Response.StatusCode.value__
        $msg = $null
        if ($_.ErrorDetails.Message) {
            try { $msg = ($_.ErrorDetails.Message | ConvertFrom-Json).error.message } catch { $msg = $_.ErrorDetails.Message }
        }
        return @{ ok = $false; status = $s; data = $null; message = $msg }
    }
}

# Normalises the several list envelopes the API uses into a flat array. GET
# endpoints are inconsistent: some return a bare array, most return { items: [] }.
function Get-Items {
    param($Response)
    if ($null -eq $Response) { return @() }
    if ($Response -is [array]) { return $Response }
    foreach ($k in @('items', 'content', 'data', 'results')) {
        if ($Response.PSObject.Properties.Name -contains $k) { return @($Response.$k) }
    }
    return @($Response)
}

# ------------------------------------------------------------------------------
# 1. Authenticate. The auth endpoints are rate limited (5 logins / 15 min per
#    email, 10 / 15 min per IP), so a failed login returns a body with no
#    accessToken -- every later call then fails with 401 UNAUTHENTICATED and it
#    looks like a permissions problem when it is really throttling. Assert the
#    token explicitly instead of trusting the HTTP status.
# ------------------------------------------------------------------------------
Write-Step "Authenticating against $ApiBase"
$login = Invoke-Api -Method Post -Path '/auth/login' -Body @{ email = $Email; password = $Password }
if (-not $login.ok) { Write-Fail "Login failed (HTTP $($login.status)): $($login.message)"; exit 1 }

$token = $login.data.accessToken
if (-not $token) { $token = $login.data.token }
if (-not $token) {
    Write-Fail 'Login succeeded but returned no access token -- most likely rate limited.'
    Write-Info 'Clear it: ssh <vm> ''sudo docker exec aia-redis redis-cli --scan --pattern "rl:login*" | xargs -r sudo docker exec -i aia-redis redis-cli DEL'''
    exit 1
}
$auth = @{ Authorization = "Bearer $token" }
Write-Ok "authenticated as $Email"

$me = Invoke-Api -Method Get -Path '/me' -Headers $auth
if (-not $me.ok) { Write-Fail "Could not read /me (HTTP $($me.status))"; exit 1 }
$orgId = $me.data.organizations[0].id
Write-Ok "organization: $($me.data.organizations[0].name) ($orgId)"

# ------------------------------------------------------------------------------
# 2. Pick the job. Applications are always created under a job, so we need one.
# ------------------------------------------------------------------------------
Write-Step 'Selecting a job'
$jobs = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/jobs" -Headers $auth).data |
        Where-Object { $_.status -eq 'OPEN' -and -not $_.archived }
if (-not $jobs) { Write-Fail 'No OPEN job found. Run seed-demo-azure.ps1 first.'; exit 1 }

if ($JobTitle -eq '*') { $job = $jobs | Select-Object -First 1 }
else                   { $job = $jobs | Where-Object { $_.title -like $JobTitle } | Select-Object -First 1 }
if (-not $job) { Write-Fail "No OPEN job matching '$JobTitle'."; exit 1 }
Write-Ok "$($job.title) [$($job.id)]"

# ------------------------------------------------------------------------------
# 3. Find or create the candidate application. Matched on candidate e-mail so
#    re-running the script does not pile up duplicate candidates.
# ------------------------------------------------------------------------------
Write-Step "Resolving the application for $To"
$list     = Get-Items (Invoke-Api -Method Get -Path "/orgs/$orgId/jobs/$($job.id)/applications" -Headers $auth).data
$existing = $list | Where-Object { $_.candidateEmail -eq $To } | Select-Object -First 1

if ($existing) {
    $appId = $existing.id
    Write-Ok "reusing existing application $appId"
} else {
    $created = Invoke-Api -Method Post -Path "/orgs/$orgId/jobs/$($job.id)/applications" `
                          -Headers $auth -Body @{ email = $To; fullName = $FullName }
    if (-not $created.ok) { Write-Fail "Could not create the application (HTTP $($created.status)): $($created.message)"; exit 1 }
    $appId = $created.data.id
    Write-Ok "created application $appId"
}

# ------------------------------------------------------------------------------
# 4. Send the invitation. This is the call that actually goes out over SMTP.
# ------------------------------------------------------------------------------
Write-Step "Sending the invitation (expires in $ExpiresInDays day(s))"
$inv = Invoke-Api -Method Post -Path "/orgs/$orgId/applications/$appId/invitations" `
                  -Headers $auth -Body @{ expiresInDays = $ExpiresInDays }
if (-not $inv.ok) { Write-Fail "Invitation failed (HTTP $($inv.status)): $($inv.message)"; exit 1 }

Write-Ok "HTTP $($inv.status) -- invitation created"
$url = $inv.data.invitationUrl
if (-not $url) { $url = $inv.data.url }
if ($url) { Write-Host "`n    invitation URL: $url" -ForegroundColor Yellow }

# ------------------------------------------------------------------------------
# 5. Read back the log. A 201 only means the row was written; whether the mail
#    actually left the building is decided asynchronously by the notifier, so the
#    log is the authoritative answer.
# ------------------------------------------------------------------------------
if (-not $NoLogs) {
    Write-Step 'Backend log (mail / smtp / invitation)'
    $logs = ssh $SshHost "sudo docker logs --since 2m aia-backend 2>&1 | grep -iE 'mail|smtp|invitation' | tail -25" 2>&1
    if ($logs) { $logs | ForEach-Object { Write-Host "    $_" } }
    else       { Write-Host '    (nothing logged)' -ForegroundColor DarkGray }

    Write-Host ''
    if ($logs -match 'Mail is disabled|mail is disabled') {
        Write-Host '    MAIL IS DISABLED -- set MAIL_ENABLED=true in /opt/aia/.env.' -ForegroundColor Red
    } elseif ($logs -match 'AuthenticationFailed|535|Username and Password not accepted') {
        Write-Host '    SMTP REJECTED THE CREDENTIALS -- check SMTP_PASSWORD (a Google App Password, 16 chars).' -ForegroundColor Red
    } elseif ($logs -match 'sent|Sent|delivered') {
        Write-Host '    Invitation e-mail accepted by the SMTP server.' -ForegroundColor Green
        Write-Host "    Check the inbox of $To (and the spam folder)." -ForegroundColor Green
    }
}

Write-Host ''
