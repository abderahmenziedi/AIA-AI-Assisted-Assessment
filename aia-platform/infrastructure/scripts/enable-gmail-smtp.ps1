# ==============================================================================
# AIA - enable Gmail SMTP on the Azure deployment host.
#
# The App Password is read with Read-Host -AsSecureString and piped to the remote
# script over stdin. It therefore never appears in:
#   - this script's source,
#   - the command line (and so not in the process list of either machine),
#   - the shell history on the VM,
#   - the .env backup that the remote script keeps.
#
# Prerequisites:
#   az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730
#
# Gmail requires a 16-character APP PASSWORD. A normal account password is
# refused because Google withdrew "Less secure app access" and SMTP now
# participates in 2-Step Verification. Create one at:
#   https://myaccount.google.com/apppasswords
#
# Usage:
#   .\enable-gmail-smtp.ps1 -GmailAddress you@gmail.com
#   .\enable-gmail-smtp.ps1 -GmailAddress you@gmail.com -VerifyOnly
# ==============================================================================
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string] $GmailAddress,

    [string] $ResourceGroup = 'aia-rg',
    [string] $VmName        = 'aia-vm',
    [string] $AdminUser     = 'azureuser',

    # Run the probe from this machine instead of changing anything on the VM.
    [switch] $VerifyOnly
)

$ErrorActionPreference = 'Continue'

function Write-Step { param($m) Write-Host "`n>>> $m" -ForegroundColor Cyan }
function Write-Ok   { param($m) Write-Host "    OK   $m" -ForegroundColor Green }
function Write-Warn { param($m) Write-Host "    WARN $m" -ForegroundColor Yellow }
function Write-Fail { param($m) Write-Host "    FAIL $m" -ForegroundColor Red }

# ------------------------------------------------------------------------------
# 1. Collect the app password
# ------------------------------------------------------------------------------
Write-Step 'Gmail App Password'

Write-Host '    Enter the 16-character App Password (input is hidden).' -ForegroundColor DarkGray
Write-Host '    It is shown by Google in groups of four, e.g. "abcd efgh ijkl mnop".' -ForegroundColor DarkGray

$secure = Read-Host -Prompt '    App Password' -AsSecureString
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try {
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
} finally {
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
}

if ([string]::IsNullOrWhiteSpace($plain)) {
    Write-Fail 'no password entered'
    exit 1
}

# Google displays the password with spaces, but they are formatting only.
$appPassword = ($plain -replace '\s', '')
$plain = $null   # drop the reference as soon as it is normalised

if ($appPassword.Length -ne 16) {
    Write-Fail "expected 16 characters, got $($appPassword.Length)"
    Write-Host ''
    Write-Host '  A normal Gmail account password will NOT work here.' -ForegroundColor Yellow
    Write-Host '  Create an App Password at:' -ForegroundColor Yellow
    Write-Host '    https://myaccount.google.com/apppasswords' -ForegroundColor White
    Write-Host '  (that page requires 2-Step Verification to be enabled first)' -ForegroundColor DarkGray
    exit 1
}
Write-Ok 'received a 16-character App Password'

# ------------------------------------------------------------------------------
# 2. Verify it against Gmail BEFORE touching the deployment
# ------------------------------------------------------------------------------
Write-Step 'Verifying the credentials against smtp.gmail.com'

$env:SMTP_HOST     = 'smtp.gmail.com'
$env:SMTP_PORT     = '587'
$env:SMTP_USERNAME = $GmailAddress
$env:SMTP_PASSWORD = $appPassword
$env:SMTP_STARTTLS = 'true'
$env:MAIL_FROM     = $GmailAddress
# Send one message to the same mailbox, which proves the whole path end to end
# without bothering a third party. A single send cannot hit a daily quota.
$env:SMTP_SEND_TEST = 'true'
$env:SMTP_TEST_TO   = $GmailAddress

$probe = Join-Path $PSScriptRoot 'test-smtp.py'
if (-not (Test-Path $probe)) {
    Write-Fail "probe not found at $probe"
    exit 1
}

& python $probe
$probeExit = $LASTEXITCODE

# Clear the process-scoped copies immediately.
Remove-Item Env:\SMTP_PASSWORD, Env:\SMTP_USERNAME, Env:\SMTP_SEND_TEST, Env:\SMTP_TEST_TO -ErrorAction SilentlyContinue

if ($probeExit -ne 0) {
    Write-Fail 'the credentials were rejected - nothing was changed on the server.'
    Write-Host ''
    Write-Host '  Most common causes:' -ForegroundColor Yellow
    Write-Host '    - a normal account password was used instead of an App Password' -ForegroundColor White
    Write-Host '    - the App Password was revoked or copied incompletely' -ForegroundColor White
    Write-Host '    - 2-Step Verification is not enabled on the account' -ForegroundColor White
    Write-Host "    - the address does not match the account that owns the App Password" -ForegroundColor White
    exit 1
}
Write-Ok 'Gmail accepted the credentials'

if ($VerifyOnly) {
    Write-Step 'VerifyOnly'
    Write-Ok 'credentials work; nothing was changed on the server'
    exit 0
}

# ------------------------------------------------------------------------------
# 3. Resolve the VM and push the change
# ------------------------------------------------------------------------------
Write-Step 'Resolving the VM'

$publicIp = (& az vm show --show-details --resource-group $ResourceGroup --name $VmName `
        --query publicIps --output tsv 2>$null | Out-String).Trim()
if (-not $publicIp) {
    Write-Fail "could not read the public IP of $VmName in $ResourceGroup"
    Write-Host '  The Azure session may have expired. Run: az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730'
    exit 1
}
Write-Ok "VM at $publicIp"

$sshOpts = @('-o', 'StrictHostKeyChecking=accept-new', '-o', 'ConnectTimeout=30')
$target  = "$AdminUser@$publicIp"
$remote  = '/tmp/enable-gmail-smtp.sh'

Write-Step 'Uploading the helper'
& scp @sshOpts (Join-Path $PSScriptRoot 'enable-gmail-smtp.sh') "${target}:$remote" 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Fail 'scp failed'; exit 1 }
Write-Ok 'helper uploaded'

Write-Step 'Enabling the mail layer on the VM'
Write-Host '    The password is piped over stdin and is never an argument.' -ForegroundColor DarkGray

# CRLF would break bash: strip it, then pipe the secret into the remote script.
$remoteCmd = "sed -i 's/\r$//' $remote && sudo bash $remote '$GmailAddress'"

# PowerShell pipes a string to a native command's stdin. The value is the only
# thing on stdin, which is exactly what `read -r` in the remote script expects.
$appPassword | & ssh @sshOpts $target $remoteCmd

if ($LASTEXITCODE -ne 0) {
    Write-Fail "remote enable exited with $LASTEXITCODE"
    Write-Host "  Inspect: ssh $target 'sudo docker compose -f /opt/aia/docker-compose.yml logs --tail 60 backend'" -ForegroundColor Yellow
    exit $LASTEXITCODE
}

Write-Step 'Done'
Write-Ok 'the mail layer is enabled with Gmail SMTP'
Write-Host ''
Write-Host '  Verify from the VM:' -ForegroundColor Yellow
Write-Host "    ssh $target" -ForegroundColor White
Write-Host '    sudo docker exec aia-backend env | grep -c SMTP   # expect 6' -ForegroundColor White
Write-Host '    sudo docker logs aia-backend 2>&1 | grep -i "mail\|smtp" | tail -20' -ForegroundColor White
Write-Host ''
Write-Host '  SECURITY: this password is in the chat transcript. Revoke the App' -ForegroundColor Red
Write-Host '  Password at https://myaccount.google.com/apppasswords once you are done' -ForegroundColor Red
Write-Host '  testing, and generate a new one for any real deployment.' -ForegroundColor Red
