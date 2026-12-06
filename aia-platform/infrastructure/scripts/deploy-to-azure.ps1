# ==============================================================================
# AIA - ship the backend stack to the Azure VM and start it.
#
# Local side of the deployment: packs the sources, copies them over SSH, then
# runs infrastructure/scripts/azure-deploy.sh on the host.
#
# Prerequisites:
#   az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730
#   infrastructure/scripts/azure-provision.ps1   (already run, VM exists)
#
# Usage:
#   .\deploy-to-azure.ps1
#   .\deploy-to-azure.ps1 -NoRunner          # skip secure code execution
#   .\deploy-to-azure.ps1 -SkipUpload        # re-run the remote script only
# ==============================================================================
[CmdletBinding()]
param(
    [string] $ResourceGroup  = 'aia-rg',
    [string] $VmName         = 'aia-vm',
    [string] $AdminUser      = 'azureuser',
    # Overrides the auto-derived <public-ip>.nip.io address when a real domain
    # has been pointed at the VM.
    [string] $SiteAddress,
    [string] $FrontendOrigin = 'https://aia-platform-frontend.vercel.app',
    [switch] $NoRunner,
    [switch] $SkipUpload
)

$ErrorActionPreference = 'Continue'
$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)

function Write-Step { param($m) Write-Host "`n>>> $m" -ForegroundColor Cyan }
function Write-Ok   { param($m) Write-Host "    OK   $m" -ForegroundColor Green }
function Write-Warn { param($m) Write-Host "    WARN $m" -ForegroundColor Yellow }
function Write-Fail { param($m) Write-Host "    FAIL $m" -ForegroundColor Red }

# ------------------------------------------------------------------------------
# 1. Resolve the VM address
# ------------------------------------------------------------------------------
Write-Step 'Resolving the VM'

$publicIp = (& az vm show --show-details --resource-group $ResourceGroup --name $VmName `
        --query publicIps --output tsv 2>$null | Out-String).Trim()
if (-not $publicIp) {
    Write-Fail "Could not read the public IP of $VmName in $ResourceGroup."
    Write-Host '  The Azure session may have expired. Run: az login --tenant 604f1a96-cbe8-43f8-abbf-f8eaf5d85730'
    exit 1
}
Write-Ok "public IP : $publicIp"

if (-not $SiteAddress) {
    # nip.io maps <ip>.nip.io back to <ip>, giving a real hostname (and therefore
    # a Let's Encrypt certificate) without owning a domain.
    $SiteAddress = "$publicIp.nip.io"
}
Write-Ok "site      : $SiteAddress"
Write-Ok "frontend  : $FrontendOrigin"
Write-Ok "runner    : $(if ($NoRunner) { 'disabled' } else { 'enabled' })"

# ------------------------------------------------------------------------------
# 2. Pack the sources
# ------------------------------------------------------------------------------
$archive = Join-Path $env:TEMP 'aia-src.tar.gz'

if (-not $SkipUpload) {
    Write-Step 'Packing sources'
    if (Test-Path $archive) { Remove-Item $archive -Force }

    Push-Location $repoRoot
    try {
        # Only source that the VM's Docker builds actually need. Build outputs
        # and VCS metadata would balloon the archive for no benefit.
        & tar -czf $archive `
            --exclude='*/node_modules' `
            --exclude='*/target' `
            --exclude='*/dist' `
            --exclude='*/.angular' `
            --exclude='*/.git' `
            --exclude='*/.vercel' `
            --exclude='*.log' `
            backend frontend runner infrastructure docker-compose.yml docker-compose.prod.yml 2>&1 |
            Where-Object { $_ -notmatch '^\s*$' } | Out-Null

        if (-not (Test-Path $archive)) {
            Write-Fail 'tar produced no archive.'
            exit 1
        }
    } finally {
        Pop-Location
    }
    $sizeMb = [math]::Round((Get-Item $archive).Length / 1MB, 1)
    Write-Ok "archive: $sizeMb MB"
}

# ------------------------------------------------------------------------------
# 3. Copy to the VM
# ------------------------------------------------------------------------------
$sshOpts = @('-o', 'StrictHostKeyChecking=accept-new', '-o', 'ConnectTimeout=30')
$target  = "$AdminUser@$publicIp"

# MinIO withdrew its official images from both Docker Hub and quay.io, so the
# pinned tags in docker-compose.yml cannot be pulled on the VM. The exact same
# pinned image is shipped as a compressed archive instead, which keeps
# docker-compose.yml unchanged and avoids an unmaintained third-party fork.
function Send-MinioImages {
    $minioImage = 'minio/minio:RELEASE.2025-04-22T22-12-26Z'
    $mcImage    = 'minio/mc:RELEASE.2025-04-16T18-13-26Z'
    $rawTar     = Join-Path $env:TEMP 'aia-minio-images.tar'
    $gzTar      = Join-Path $env:TEMP 'aia-minio-images.tar.gz'

    foreach ($img in @($minioImage, $mcImage)) {
        & docker image inspect $img *> $null
        if ($LASTEXITCODE -ne 0) {
            Write-Warn "$img is not available locally - cannot ship it."
            Write-Warn '  The VM will fail unless that image is present.'
            return $false
        }
    }

    Write-Step 'Compressing object-storage images'
    foreach ($f in @($rawTar, $gzTar)) { if (Test-Path $f) { Remove-Item $f -Force } }

    & docker save -o $rawTar $minioImage $mcImage
    if ($LASTEXITCODE -ne 0) { Write-Fail 'docker save failed.'; return $false }

    # .NET gzip rather than a shell pipe: PowerShell mangles binary streams.
    $src = [IO.File]::OpenRead($rawTar)
    $dst = [IO.File]::Create($gzTar)
    $gzip = New-Object IO.Compression.GZipStream($dst, [IO.Compression.CompressionMode]::Compress)
    try { $src.CopyTo($gzip) } finally { $gzip.Dispose(); $dst.Dispose(); $src.Dispose() }
    Remove-Item $rawTar -Force

    $gzMb = [math]::Round((Get-Item $gzTar).Length / 1MB, 0)
    Write-Ok "images compressed to $gzMb MB"

    # A single ~80 MB scp is long enough to be reset by an idle NAT/firewall.
    # ServerAliveInterval keeps the channel warm; the sha256 check makes a
    # truncated upload impossible to mistake for a successful one.
    Write-Step 'Uploading object-storage images'
    $remoteHash = (& ssh @sshOpts $target `
            "sudo sha256sum /tmp/aia-minio-images.tar.gz 2>/dev/null | cut -d' ' -f1" 2>$null | Out-String).Trim()
    $localHash = (Get-FileHash $gzTar -Algorithm SHA256).Hash.ToLower()

    if ($remoteHash -eq $localHash) {
        Write-Ok 'archive already fully uploaded'
    } else {
        $uploadOpts = $sshOpts + @('-o', 'ServerAliveInterval=20', '-o', 'ServerAliveCountMax=6')
        $uploaded = $false
        for ($attempt = 1; $attempt -le 3; $attempt++) {
            Write-Host "    attempt $attempt of 3..." -ForegroundColor DarkGray
            & scp @uploadOpts $gzTar "${target}:/tmp/aia-minio-images.tar.gz" 2>&1 | Out-Null

            $remoteHash = (& ssh @uploadOpts $target `
                    "sudo sha256sum /tmp/aia-minio-images.tar.gz 2>/dev/null | cut -d' ' -f1" 2>$null | Out-String).Trim()
            if ($remoteHash -eq $localHash) { $uploaded = $true; break }
            Write-Warn "attempt $attempt did not complete - retrying"
        }
        if (-not $uploaded) {
            Write-Fail 'the image archive could not be uploaded after 3 attempts.'
            Write-Warn "Kept locally at: $gzTar"
            return $false
        }
        Write-Ok 'image archive uploaded and verified (sha256)'
    }

    Remove-Item $gzTar -Force
    return $true
}

if (-not $SkipUpload) {
    Write-Step 'Uploading to the VM'

    & scp @sshOpts $archive "${target}:/tmp/aia-src.tar.gz" 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Fail 'scp of the source archive failed.'; exit 1 }
    Write-Ok 'source archive uploaded'

    & scp @sshOpts (Join-Path $PSScriptRoot 'azure-deploy.sh') "${target}:/tmp/azure-deploy.sh" 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Fail 'scp of azure-deploy.sh failed.'; exit 1 }
    Write-Ok 'deploy script uploaded'

    # Only transfer the ~120 MB of images when the host does not already have
    # them, so redeploys stay fast.
    $hasImages = (& ssh @sshOpts $target `
            "sudo docker image inspect minio/minio:RELEASE.2025-04-22T22-12-26Z >/dev/null 2>&1 && echo yes || echo no" 2>$null |
        Out-String).Trim()

    if ($hasImages -eq 'yes') {
        Write-Ok 'object-storage images already on the VM'
    } else {
        if (-not (Send-MinioImages)) { exit 1 }
    }
}

# ------------------------------------------------------------------------------
# 4. Run the remote deploy
# ------------------------------------------------------------------------------
Write-Step 'Deploying on the VM (this can take 10+ minutes on a cold build)'

$runnerFlag = if ($NoRunner) { '' } else { ' --with-runner' }
# CRLF must go: bash rejects a script with Windows line endings.
$remoteCmd = "sed -i 's/\r$//' /tmp/azure-deploy.sh && sudo bash /tmp/azure-deploy.sh '$SiteAddress' '$FrontendOrigin'$runnerFlag"

& ssh @sshOpts $target $remoteCmd
$exitCode = $LASTEXITCODE

if ($exitCode -ne 0) {
    Write-Fail "Remote deploy exited with code $exitCode."
    Write-Host ''
    Write-Host "  Inspect the host:  ssh $target" -ForegroundColor Yellow
    Write-Host '    docker ps -a --filter name=aia-' -ForegroundColor White
    Write-Host '    docker compose logs --tail 100 backend' -ForegroundColor White
    exit $exitCode
}

Write-Step 'Done'
Write-Ok "API health : https://$SiteAddress/actuator/health"
Write-Ok "Frontend   : $FrontendOrigin"
Write-Host ''
Write-Host '  Set these on the Vercel project, then redeploy the frontend:' -ForegroundColor Yellow
Write-Host "    AIA_API_BASE_URL = https://$SiteAddress/api/v1" -ForegroundColor White
Write-Host "    AIA_WS_URL       = wss://$SiteAddress/ws" -ForegroundColor White
