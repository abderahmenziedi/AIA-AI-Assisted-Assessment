# ==============================================================================
# AIA - Azure for Students provisioning
#
# Creates the single-VM deployment target described in
# docs/deployment/DEPLOYMENT.md. Everything the application needs (MySQL,
# Redis, RabbitMQ, MinIO, the Docker-socket runner) runs as containers on this
# one host, so the compose file needs no changes.
#
# Prerequisites:
#   az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730
#
# The ESPRIT tenant enforces MFA, so this script never authenticates on its
# own - it fails fast if the stored session is expired rather than prompting.
#
# Usage:
#   .\azure-provision.ps1                     # create / update the VM
#   .\azure-provision.ps1 -WhatIf             # show what would be created
#   .\azure-provision.ps1 -Delete             # remove the whole resource group
# ==============================================================================
[CmdletBinding()]
param(
    [string] $ResourceGroup = 'aia-rg',
    [string] $Location      = 'francecentral',
    [string] $VmName        = 'aia-vm',
    [string] $AdminUser     = 'azureuser',
    # NOTE: the older Standard_B2ms / Standard_B2s names are NOT offered in
    # francecentral - only the v2 Bsv2 family is. B2as_v2 (AMD, 2 vCPU / 8 GB)
    # is the smallest size that comfortably runs MySQL + Redis + RabbitMQ +
    # MinIO + the JVM backend together. B2s_v2 is the Intel equivalent.
    [ValidateSet('Standard_B2as_v2', 'Standard_B2s_v2', 'Standard_B4as_v2', 'Standard_B4s_v2')]
    [string] $VmSize        = 'Standard_B2as_v2',
    [switch] $Delete,
    [switch] $WhatIf
)

# NOTE: NOT 'Stop'. The Azure CLI writes progress notices, region cost tips and
# Python warnings to stderr, and PowerShell 5.1 promotes any native stderr line
# to a terminating NativeCommandError under 'Stop' - even on success. Native
# commands are validated through $LASTEXITCODE instead, which is the reliable
# signal.
$ErrorActionPreference = 'Continue'

function Write-Step   { param($m) Write-Host "`n>>> $m" -ForegroundColor Cyan }
function Write-Ok     { param($m) Write-Host "    OK   $m" -ForegroundColor Green }
function Write-Warn   { param($m) Write-Host "    WARN $m" -ForegroundColor Yellow }
function Write-Fail   { param($m) Write-Host "    FAIL $m" -ForegroundColor Red }

# Azure CLI chatter that is never an error.
$script:AzNoise = 'Selecting ".*" may reduce your costs|UserWarning|cryptography|^\(Node\)|Debugger|^$|^\s*\d+%'

function Invoke-Az {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]] $Args)
    if ($WhatIf) {
        Write-Host "    [whatif] az $($Args -join ' ')" -ForegroundColor DarkGray
        return
    }
    & az @Args 2>&1 | ForEach-Object {
        if ($_ -is [System.Management.Automation.ErrorRecord]) {
            if ($_.Exception.Message -notmatch $script:AzNoise) { Write-Host "    $($_.Exception.Message)" -ForegroundColor DarkGray }
        } elseif ("$_" -notmatch $script:AzNoise) {
            Write-Host "    $_"
        }
    }
    if ($LASTEXITCODE -ne 0) { throw "az $($Args -join ' ') failed with exit code $LASTEXITCODE" }
}

# Read-only helper: returns stdout as a string, never throws, never prints.
# Deliberately NOT named Get-Az - that is a built-in Azure PowerShell cmdlet and
# would shadow this function, producing an ambiguous-parameter binding error.
#
# Callers MUST use long-form Azure CLI flags (--output, not -o; --show-details,
# not -d). PowerShell binds any single-dash token to a parameter of this
# function, and abbreviations like -o are ambiguous with -OutVariable/-OutBuffer.
function Invoke-AzRead {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]] $Args)
    $out = & az @Args 2>$null
    if ($LASTEXITCODE -ne 0) { return $null }
    return ($out | Out-String).Trim()
}

# ------------------------------------------------------------------------------
# 0. Preflight - verify identity WITHOUT triggering an interactive login.
#    A stale token is the single most common failure here (AADSTS50078).
# ------------------------------------------------------------------------------
Write-Step 'Checking Azure session'

if (-not (Get-Command az -ErrorAction SilentlyContinue)) {
    Write-Fail 'Azure CLI not found. Install it: winget install Microsoft.AzureCLI'
    exit 1
}

$accountJson = Invoke-AzRead account show --output json
if (-not $accountJson -or $accountJson -match 'AADSTS|Please run .az login') {
    Write-Fail 'No usable Azure session (token expired or MFA required).'
    Write-Host ''
    Write-Host '  Run this yourself in a terminal, then re-run this script:' -ForegroundColor Yellow
    Write-Host '    az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730' -ForegroundColor White
    Write-Host ''
    exit 1
}

$account = $accountJson | ConvertFrom-Json
Write-Ok "subscription : $($account.name)"
Write-Ok "account      : $($account.user.name)"
Write-Ok "tenant       : $($account.tenantId)"

if ($account.name -notmatch 'Students') {
    Write-Warn "Not an Azure for Students subscription - make sure that is intentional."
}

# ------------------------------------------------------------------------------
# Delete mode
# ------------------------------------------------------------------------------
if ($Delete) {
    Write-Step "Deleting resource group '$ResourceGroup' and everything in it"
    Write-Warn 'This is irreversible. Press Ctrl+C within 10s to abort.'
    Start-Sleep -Seconds 10
    Invoke-Az group delete --name $ResourceGroup --yes --no-wait
    Write-Ok 'Delete accepted (running in the background on Azure)'
    exit 0
}

# ------------------------------------------------------------------------------
# 1. Resource group
# ------------------------------------------------------------------------------
Write-Step "Resource group '$ResourceGroup' in $Location"
Invoke-Az group create --name $ResourceGroup --location $Location --output table | Out-Null
Write-Ok 'resource group ready'

# ------------------------------------------------------------------------------
# 2. Virtual machine
#    Ubuntu 24.04, SSH keys generated locally if absent. No password auth.
# ------------------------------------------------------------------------------
Write-Step "Virtual machine '$VmName' ($VmSize)"

# A "not found" response is the normal first-run path. Get-Az swallows stderr
# and reports failure as $null, so no exception handling is needed here.
$existing = Invoke-AzRead vm show --resource-group $ResourceGroup --name $VmName --query id --output tsv

if ($existing) {
    Write-Ok 'VM already exists - leaving it alone'
} else {
    Invoke-Az vm create `
        --resource-group $ResourceGroup `
        --name $VmName `
        --image Ubuntu2404 `
        --size $VmSize `
        --admin-username $AdminUser `
        --generate-ssh-keys `
        --public-ip-sku Standard `
        --output table | Out-Null
    Write-Ok 'VM created'
}

# ------------------------------------------------------------------------------
# 3. Network - only 80/443 need to be public.
#    MySQL/Redis/RabbitMQ/MinIO stay reachable only from inside the VM.
# ------------------------------------------------------------------------------
Write-Step 'Opening ports 80 and 443 (nothing else is exposed)'
# az vm open-port accepts a single port or one range per call - passing a
# comma/space separated list is rejected with SecurityRuleInvalidPortRange.
# Priorities must be unique per direction, and az vm create already consumed
# 1000 for default-allow-ssh, so start above it.
$nsgName = "$VmName" + 'NSG'
$existingRules = @()
$ruleJson = Invoke-AzRead network nsg rule list --nsg-name $nsgName --resource-group $ResourceGroup --query "[].name" --output json
if ($ruleJson) { $existingRules = @($ruleJson | ConvertFrom-Json) }

$portPriorities = @{ 80 = 1010; 443 = 1011 }
foreach ($port in @(80, 443)) {
    $ruleName = "open-port-$port"
    if ($existingRules -contains $ruleName) {
        Write-Ok "$port/tcp already open (rule $ruleName)"
        continue
    }
    Invoke-Az vm open-port --resource-group $ResourceGroup --name $VmName --port $port --priority $portPriorities[$port]
    Write-Ok "$port/tcp open"
}
Write-Ok 'web ports ready'

# ------------------------------------------------------------------------------
# 4. Summary
# ------------------------------------------------------------------------------
Write-Step 'Summary'
$ip     = Invoke-AzRead vm show --show-details --resource-group $ResourceGroup --name $VmName --query publicIps --output tsv
$status = Invoke-AzRead vm get-instance-view --resource-group $ResourceGroup --name $VmName --query "instanceView.statuses[1].displayStatus" --output tsv

if ($WhatIf) {
    Write-Warn 'WhatIf mode - nothing was actually created.'
} else {
    Write-Ok "public IP : $ip"
    Write-Ok "power     : $status"
    Write-Host ''
    Write-Host '  Next steps on the VM:' -ForegroundColor Yellow
    Write-Host "    ssh $AdminUser@$ip"
    Write-Host '    sudo apt-get update && sudo apt-get install -y docker.io docker-compose-v2 git'
    Write-Host '    sudo usermod -aG docker $USER && newgrp docker'
    Write-Host '    git clone https://github.com/waelghribi/aia-platform.git && cd aia-platform'
    Write-Host '    cp .env.example .env    # edit every secret'
    Write-Host '    docker compose up -d'
    Write-Host '    docker compose --profile runner up -d   # opt in to code execution'
    Write-Host ''
    Write-Host '  Full walkthrough: docs/deployment/DEPLOYMENT.md' -ForegroundColor DarkGray
}
