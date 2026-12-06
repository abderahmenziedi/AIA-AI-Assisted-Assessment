# =============================================================================
# AIA - global search demonstration (roadmap gap B2).
#
# Logs in as a recruiter and exercises the cross-entity search endpoint,
# contrasting the single-term path with the new conjunctive multi-term path.
#
# Usage:
#   $env:DEMO_EMAIL = "recruiter@example.com"
#   $env:DEMO_PASSWORD = "secret"
#   .\demo-search-check.ps1
#
# The organization id is read from the authenticated profile, so it does not
# need to be supplied. Override with $env:DEMO_ORG if a user spans several.
# =============================================================================
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'

if (-not $env:DEMO_EMAIL -or -not $env:DEMO_PASSWORD) {
  Write-Output "ERROR: set DEMO_EMAIL and DEMO_PASSWORD environment variables."
  exit 1
}

$login = Invoke-RestMethod -Method Post -Uri "$base/auth/login" `
  -ContentType 'application/json' `
  -Body (@{ email = $env:DEMO_EMAIL; password = $env:DEMO_PASSWORD } | ConvertTo-Json)
$headers = @{ Authorization = "Bearer $($login.accessToken)" }

$org = $env:DEMO_ORG
if (-not $org) {
  # /me exposes the caller's ACTIVE organization memberships.
  $me = Invoke-RestMethod -Uri "$base/me" -Headers $headers
  $org = $me.organizations[0].id
}
if (-not $org) {
  Write-Output "ERROR: could not resolve an organization for this user."
  exit 1
}
Write-Output "Organization: $org"
Write-Output ""

function Show-Search($query) {
  $uri = "$base/orgs/$org/search?q=$([uri]::EscapeDataString($query))&limit=5"
  $response = Invoke-RestMethod -Uri $uri -Headers $headers
  $summary = ($response.hits | ForEach-Object { "$($_.type)/$($_.title)" }) -join ' | '
  if (-not $summary) { $summary = '(no hits)' }
  Write-Output ("  '" + $query + "'  ->  " + $summary)
}

Write-Output "Single term (direct LIKE path, unchanged):"
Show-Search "senior"
Show-Search "backend"
Write-Output ""

Write-Output "Multi term - conjunctive, every token must match (NEW):"
Write-Output "  Note the reversed and reordered queries: the old code searched for"
Write-Output "  the literal substring, so 'engineer senior' returned nothing."
Show-Search "senior engineer"
Show-Search "engineer senior"
Show-Search "senior backend engineer"
Write-Output ""

Write-Output "A token that matches nothing rejects the whole record:"
Show-Search "backend kotlin"
Write-Output ""

Write-Output "Wildcards stay literal (no injection, no full dump):"
Show-Search "%"
Show-Search "100_%"
