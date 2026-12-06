<#
.SYNOPSIS
    Converts an image to PNG using the imaging stack built into Windows.

.DESCRIPTION
    LaTeX cannot include .jfif / .jpeg-2000 / .webp files directly; the
    \includegraphics command only understands PNG, JPEG, PDF and EPS. This
    helper decodes any image Windows can read and re-encodes it as a PNG so it
    can be embedded in the report.

.PARAMETER Source
    Image file to convert.

.PARAMETER Destination
    Path of the PNG file to write.

.EXAMPLE
    .\convert-image-to-png.ps1 -Source 'D:\logo.jfif' -Destination '.\img\logo.png'
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [string] $Source,
    [Parameter(Mandatory = $true)] [string] $Destination
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationCore

$Source = (Resolve-Path -LiteralPath $Source).Path
$destinationDirectory = Split-Path -Parent $Destination
if ($destinationDirectory -and -not (Test-Path -LiteralPath $destinationDirectory)) {
    New-Item -ItemType Directory -Path $destinationDirectory -Force | Out-Null
}

# OnLoad keeps the whole bitmap in memory so the source file can be closed
# immediately afterwards.
$sourceStream = [System.IO.File]::OpenRead($Source)
try {
    $decoder = [System.Windows.Media.Imaging.BitmapDecoder]::Create($sourceStream, 'PreservePixelFormat', 'OnLoad')
    $frame   = $decoder.Frames[0]

    Write-Output ("source      : {0} x {1} px, format={2}, dpi={3}x{4}" -f `
        $frame.PixelWidth, $frame.PixelHeight, $frame.Format, $frame.DpiX, $frame.DpiY)

    $encoder = New-Object System.Windows.Media.Imaging.PngBitmapEncoder
    $encoder.Frames.Add($frame)

    $destinationStream = [System.IO.File]::Create($Destination)
    try { $encoder.Save($destinationStream) } finally { $destinationStream.Dispose() }
}
finally {
    $sourceStream.Dispose()
}

$written = Get-Item -LiteralPath $Destination
Write-Output ("written     : {0} ({1:N0} bytes)" -f $written.FullName, $written.Length)
