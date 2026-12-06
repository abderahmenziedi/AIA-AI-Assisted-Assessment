$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$hog  = 'http://localhost:8025/api/v2/messages'
$stamp = Get-Date -Format 'yyyyMMddHHmmss'

function CallReq($method, $url, $token, $body) {
  $headers = @{}
  if ($token) { $headers.Authorization = "Bearer $token" }
  $params = @{ Method = $method; Uri = $url; Headers = $headers; TimeoutSec = 15 }
  if ($null -ne $body) { $params.ContentType = 'application/json'; $params.Body = ($body | ConvertTo-Json -Depth 8) }
  $resp = Invoke-RestMethod @params
  return $resp
}

function AllHogMessages {
  (Invoke-RestMethod -Uri $hog -TimeoutSec 5).items
}

function MessageText($m) {
  $sb = New-Object System.Text.StringBuilder
  if ($m.Content.Body) { [void]$sb.Append($m.Content.Body) }
  foreach ($p in @($m.Content.Parts)) {
    if ($p.Body) { [void]$sb.Append(' ').Append($p.Body) }
    foreach ($sub in @($p.Parts)) { if ($sub.Body) { [void]$sb.Append(' ').Append($sub.Body) } }
  }
  return $sb.ToString()
}

Write-Output "== 1/5 register org + recruiter =="
$email = "b3.recruiter-$stamp@demo.aia"
$password = 'Demo!23456'
CallReq POST "$base/auth/register" $null @{ email = $email; password = $password; fullName = 'B3 Recruiter' } | Out-Null
$login = CallReq POST "$base/auth/login" $null @{ email = $email; password = $password }
$token = $login.accessToken
$org = (CallReq GET "$base/me" $token $null).organizations[0].id
Write-Output "org=$org"

Write-Output "== 2/5 create job + open =="
$job = CallReq POST "$base/orgs/$org/jobs" $token @{ title = 'Senior Backend Engineer'; description = 'Own our core platform services.'; seniorityLevel = 'SENIOR'; location = 'Paris'; stack = @('Java','Spring','MySQL'); salaryRange = $null }
CallReq POST "$base/orgs/$org/jobs/$($job.id)/status" $token @{ status = 'OPEN' } | Out-Null
Write-Output "job=$($job.id)"

Write-Output "== 3/5 create application + invitation =="
$cand = "b3.relance-$stamp@example.com"
$app = CallReq POST "$base/orgs/$org/jobs/$($job.id)/applications" $token @{ email = $cand; fullName = 'B3 Relance Candidate'; phone = $null }
$inv = CallReq POST "$base/orgs/$org/applications/$($app.id)/invitations" $token @{ expiresInDays = 7 }
$tokenRaw = $inv.invitationUrl.Split('/')[-1]
Write-Output "application=$($app.id) invitation=$($inv.id) token=$tokenRaw"
Set-Content -Path 'C:\Users\user\AppData\Local\Temp\opencode\b3-invite-token.txt' -Value $tokenRaw

Write-Output "== 4/5 wait for invite e-mail in MailHog =="
$inviteMsg = $null
for ($i = 0; $i -lt 12; $i++) {
  Start-Sleep -Seconds 2
  $msgs = AllHogMessages
  $inviteMsg = $msgs | Where-Object { $_.Content.Subject -like "*invited to an interview*" } | Select-Object -First 1
  if ($inviteMsg) { break }
}
if (-not $inviteMsg) { throw "Invitation e-mail never arrived; MailHog message count = $(@($msgs).Count)" }
Write-Output "INVITE EMAIL: to=$($inviteMsg.Content.Headers.To) subject='$($inviteMsg.Content.Subject)'"
$text = MessageText $inviteMsg
$hasLink = ($text -match 'http://localhost:8080/api/v1/candidate/invitations/')
$hasExpiry = ($text -match 'expire|7 days|days')
Write-Output "  body-contains-link=$hasLink body-contains-expiry=$hasExpiry"
Write-Output "--- body (first 500 chars) ---"
Write-Output $text.Substring(0, [Math]::Min(500, $text.Length))

Write-Output "== 5/5 wait for reminder reissue (sweep every 30s) =="
$reminderMsg = $null
for ($i = 0; $i -lt 40; $i++) {
  Start-Sleep -Seconds 3
  $candMsgs = @(AllHogMessages | Where-Object { $_.Content.Headers.To -like "*$cand*" })
  if ($candMsgs.Count -ge 2) { $reminderMsg = $candMsgs[0]; break }
}
if (-not $reminderMsg) {
  $candMsgs = @(AllHogMessages | Where-Object { $_.Content.Headers.To -like "*$cand*" })
  Write-Output "REMINDER NOT SEEN YET - candidate message count: $($candMsgs.Count)"
} else {
  Write-Output "REMINDER EMAIL: to=$($reminderMsg.Content.Headers.To) subject='$($reminderMsg.Content.Subject)'"
  $text2 = MessageText $reminderMsg
  $hasLink2 = ($text2 -match 'http://localhost:8080/api/v1/candidate/invitations/')
  Write-Output "  body-contains-link=$hasLink2 sent=$($reminderMsg.Created)"
  $all = @(AllHogMessages | Where-Object { $_.Content.Headers.To -like "*$cand*" })
  Write-Output "  candidate message count=$($all.Count), subjects:"
  $all | ForEach-Object { Write-Output "    - $($_.Content.Subject)  @ $($_.Created)" }
}
Write-Output "DONE"