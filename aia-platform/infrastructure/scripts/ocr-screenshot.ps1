<#
.SYNOPSIS
    Extracts the text content of a screenshot using the OCR engine built
    into Windows (Windows.Media.Ocr).

.DESCRIPTION
    Used to review UI captures without an image viewer: the screenshots taken
    from the Azure portal and from the AIA web application are read as text so
    that their captions in the report can be written from the real content
    rather than from assumptions.

.PARAMETER Path
    One or more image files (png, jpg, bmp, tif).

.PARAMETER Layout
    Also print, for every word, its position on the image as a percentage of
    the width and of the height (x% from the left edge, y% from the top edge).
    Useful to verify where a visual element actually sits on a page.

.EXAMPLE
    .\ocr-screenshot.ps1 -Path 'D:\PFE WAEL\azure1.png'

.EXAMPLE
    .\ocr-screenshot.ps1 -Path '.\cover.png' -Layout
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string[]] $Path,

    [switch] $Layout
)

$ErrorActionPreference = 'Stop'

Add-Type -AssemblyName System.Runtime.WindowsRuntime

# Windows Runtime exposes async operations; project them onto .NET tasks so
# that they can be awaited from PowerShell 5.1.
$asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() |
    Where-Object {
        $_.Name -eq 'AsTask' -and
        $_.GetParameters().Count -eq 1 -and
        $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
    })[0]

function Await {
    param($Operation, [Type] $ResultType)
    $asTask = $asTaskGeneric.MakeGenericMethod($ResultType)
    $netTask = $asTask.Invoke($null, @($Operation))
    $netTask.Wait(-1) | Out-Null
    $netTask.Result
}

[void][Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
[void][Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]
[void][Windows.Graphics.Imaging.BitmapDecoder, Windows.Foundation, ContentType = WindowsRuntime]

$engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages()
if (-not $engine) {
    throw 'No OCR language pack is installed for the current user profile.'
}

foreach ($file in $Path) {
    if (-not (Test-Path -LiteralPath $file)) {
        Write-Warning "Not found: $file"
        continue
    }

    $resolved = (Resolve-Path -LiteralPath $file).Path

    $storageFile = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync($resolved)) ([Windows.Storage.StorageFile])
    $stream      = Await ($storageFile.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
    $decoder     = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder])
    $bitmap      = Await ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])

    Write-Output "===== $resolved ($($bitmap.PixelWidth)x$($bitmap.PixelHeight)) ====="

    $result = Await ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult])
    foreach ($line in $result.Lines) {
        Write-Output $line.Text

        if ($Layout) {
            foreach ($word in $line.Words) {
                $rect = $word.BoundingRect
                # BoundingRect is in pixels, origin at the top-left corner.
                $xPercent = [Math]::Round(100 * $rect.X / $bitmap.PixelWidth, 1)
                $yPercent = [Math]::Round(100 * $rect.Y / $bitmap.PixelHeight, 1)
                Write-Output ("            {0,-22} x={1,5}%  y={2,5}%  w={3,5}%" -f `
                    $word.Text, $xPercent, $yPercent, [Math]::Round(100 * $rect.Width / $bitmap.PixelWidth, 1))
            }
        }
    }

    $stream.Dispose()
}
