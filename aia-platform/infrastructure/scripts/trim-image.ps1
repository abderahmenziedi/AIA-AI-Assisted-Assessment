<#
.SYNOPSIS
    Crops the uniform border around an image and writes a trimmed PNG.

.DESCRIPTION
    Logos and screenshots frequently carry wide white margins, which makes
    \includegraphics sizing unpredictable: asking for a 15 mm height then yields
    only a few millimetres of visible artwork. This helper finds the bounding
    box of the ink and crops the image to it, so that the dimensions used in
    the report correspond to what the reader actually sees.

    A few pixels of the outer edge are ignored by default, because exported
    images sometimes carry a faint 1-pixel frame that would otherwise defeat
    the crop.

.PARAMETER Source
    Image file to trim.

.PARAMETER Destination
    Path of the trimmed PNG to write. Defaults to overwriting the source.

.PARAMETER Threshold
    A pixel counts as ink when at least one channel is below this value
    (0 = black ... 255 = white). Lower it to trim aggressively.

.PARAMETER Padding
    Extra pixels of margin to keep around the detected artwork.

.PARAMETER IgnoreBorder
    Number of pixels along each edge that are excluded from the ink search.

.EXAMPLE
    .\trim-image.ps1 -Source '.\img\logo.png' -Destination '.\img\logo-trimmed.png'

.EXAMPLE
    .\trim-image.ps1 -Source '.\img\logo.png' -Padding 4
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)] [string] $Source,
    [string] $Destination,
    [int]    $Threshold    = 245,
    [int]    $Padding      = 2,
    [int]    $IgnoreBorder = 2
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationCore

$Source = (Resolve-Path -LiteralPath $Source).Path
if (-not $Destination) { $Destination = $Source }

$stream = [System.IO.File]::OpenRead($Source)
try {
    $decoder = [System.Windows.Media.Imaging.BitmapDecoder]::Create($stream, 'PreservePixelFormat', 'OnLoad')
    $frame   = $decoder.Frames[0]
    $convert = New-Object System.Windows.Media.Imaging.FormatConvertedBitmap($frame, [System.Windows.Media.PixelFormats]::Bgr24, $null, 0)

    $width  = $convert.PixelWidth
    $height = $convert.PixelHeight
    $stride = $width * 3
    $pixels = New-Object byte[] ($stride * $height)
    $convert.CopyPixels($pixels, $stride, 0)
}
finally {
    # Release the file before writing: Destination may be the same path, and
    # OnLoad has already materialised the whole bitmap in memory.
    $stream.Dispose()
}

$searchLeft   = [Math]::Min($IgnoreBorder, [int]($width / 4))
$searchTop    = [Math]::Min($IgnoreBorder, [int]($height / 4))
$searchRight  = $width - $searchLeft
$searchBottom = $height - $searchTop

$minX = [int]::MaxValue; $maxX = -1
$minY = [int]::MaxValue; $maxY = -1

for ($y = $searchTop; $y -lt $searchBottom; $y++) {
    $rowStart = $y * $stride
    for ($x = $searchLeft; $x -lt $searchRight; $x++) {
        $offset = $rowStart + $x * 3
        if ($pixels[$offset] -lt $Threshold -or
            $pixels[$offset + 1] -lt $Threshold -or
            $pixels[$offset + 2] -lt $Threshold) {
            if ($x -lt $minX) { $minX = $x }
            if ($x -gt $maxX) { $maxX = $x }
            if ($y -lt $minY) { $minY = $y }
            if ($y -gt $maxY) { $maxY = $y }
        }
    }
}

if ($maxX -lt 0) { throw "No ink found in $Source at threshold $Threshold." }

$cropX = [Math]::Max(0, $minX - $Padding)
$cropY = [Math]::Max(0, $minY - $Padding)
$cropW = [Math]::Min($width  - $cropX, ($maxX - $minX + 1) + 2 * $Padding)
$cropH = [Math]::Min($height - $cropY, ($maxY - $minY + 1) + 2 * $Padding)

Write-Output ("source      : {0} x {1} px" -f $width, $height)
Write-Output ("ink bbox    : x={0}..{1}  y={2}..{3}" -f $minX, $maxX, $minY, $maxY)
Write-Output ("cropped     : {0} x {1} px  (offset {2},{3})  new ratio={4:N2}" -f `
    $cropW, $cropH, $cropX, $cropY, ($cropW / $cropH))

$rectangle = New-Object System.Windows.Int32Rect($cropX, $cropY, $cropW, $cropH)
$cropped   = New-Object System.Windows.Media.Imaging.CroppedBitmap($frame, $rectangle)

# PngBitmapEncoder only accepts BitmapFrame entries, while CroppedBitmap is
# a plain BitmapSource; BitmapFrame.Create bridges the two.
$encoder = New-Object System.Windows.Media.Imaging.PngBitmapEncoder
$encoder.Frames.Add([System.Windows.Media.Imaging.BitmapFrame]::Create($cropped))

$destinationStream = [System.IO.File]::Create($Destination)
try { $encoder.Save($destinationStream) } finally { $destinationStream.Dispose() }

$written = Get-Item -LiteralPath $Destination
Write-Output ("written     : {0} ({1:N0} bytes)" -f $written.FullName, $written.Length)
