#requires -Version 5.1
<#
.SYNOPSIS
    Renders the Aluro Fan v2.1 launcher icons as PNGs for all legacy densities.

.DESCRIPTION
    Draws the same geometric mark as app/res/drawable/ic_launcher_foreground.xml
    with System.Drawing: a dark graphite rounded square (or a circle for the
    round icon), a thin cyan gradient ring and a six-blade swept impeller in the
    middle. The drawing is supersampled at 1024 px and downscaled with
    high-quality bicubic filtering for clean anti-aliasing.

    The script is deterministic, has no external dependencies besides
    System.Drawing, and resolves the repository root from its own location so it
    can be started from any working directory.

.PARAMETER RepoRoot
    Repository root. Defaults to the parent directory of this script.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File tools\generate-icons.ps1
#>
[CmdletBinding()]
param(
    [string]$RepoRoot = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($RepoRoot)) {
    $RepoRoot = Split-Path -Parent $PSScriptRoot
}
if (-not (Test-Path -LiteralPath $RepoRoot -PathType Container)) {
    throw "Repository root not found: $RepoRoot"
}

Add-Type -AssemblyName System.Drawing

$designSize = 108.0
$masterSize = 1024
$resRoot = Join-Path $RepoRoot 'app\res'

$colorBackground = [System.Drawing.Color]::FromArgb(255, 11, 17, 23)   # #0B1117
$colorBackgroundCenter = [System.Drawing.Color]::FromArgb(255, 17, 26, 35) # #111A23
$colorRingStart = [System.Drawing.Color]::FromArgb(255, 56, 189, 248)  # #38BDF8
$colorRingEnd = [System.Drawing.Color]::FromArgb(255, 34, 211, 238)    # #22D3EE

function New-RoundedRectanglePath {
    param(
        [float]$X,
        [float]$Y,
        [float]$Width,
        [float]$Height,
        [float]$Radius
    )
    $path = [System.Drawing.Drawing2D.GraphicsPath]::new()
    $diameter = $Radius * 2.0
    $path.AddArc($X, $Y, $diameter, $diameter, 180.0, 90.0)
    $path.AddArc($X + $Width - $diameter, $Y, $diameter, $diameter, 270.0, 90.0)
    $path.AddArc($X + $Width - $diameter, $Y + $Height - $diameter, $diameter, $diameter, 0.0, 90.0)
    $path.AddArc($X, $Y + $Height - $diameter, $diameter, $diameter, 90.0, 90.0)
    $path.CloseFigure()
    return $path
}

function New-BladePath {
    param(
        [float]$Center,
        [float]$Scale,
        [float]$RotationDegrees
    )

    $radians = $RotationDegrees * [Math]::PI / 180.0
    $cos = [Math]::Cos($radians)
    $sin = [Math]::Sin($radians)

    $transform = {
        param([double]$X, [double]$Y)
        $dx = $X - 54.0
        $dy = $Y - 54.0
        $rx = 54.0 + ($dx * $cos - $dy * $sin)
        $ry = 54.0 + ($dx * $sin + $dy * $cos)
        return [System.Drawing.PointF]::new(
            [float]($Center + ($rx - 54.0) * $Scale),
            [float]($Center + ($ry - 54.0) * $Scale))
    }

    $rootA = & $transform 51.78 47.89
    $leadC1 = & $transform 55.05 42.05
    $leadC2 = & $transform 67.19 35.16
    $tipA = & $transform 75.38 34.41
    $tipB = & $transform 77.01 36.34
    $trailC1 = & $transform 74.49 43.56
    $trailC2 = & $transform 59.45 43.31
    $rootB = & $transform 56.22 47.89

    $path = [System.Drawing.Drawing2D.GraphicsPath]::new()
    $path.AddBezier($rootA, $leadC1, $leadC2, $tipA)
    $path.AddLine($tipA, $tipB)
    $path.AddBezier($tipB, $trailC1, $trailC2, $rootB)
    $path.CloseFigure()
    return $path
}

function New-IconMaster {
    param([bool]$Round)

    $size = [float]$masterSize
    $scale = $size / $designSize
    $bitmap = [System.Drawing.Bitmap]::new($masterSize, $masterSize, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    $graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $graphics.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $graphics.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $graphics.Clear([System.Drawing.Color]::Transparent)

    # Dark graphite plate: rounded square for the standard icon, circle for round.
    if ($Round) {
        $backgroundPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
        $backgroundPath.AddEllipse(0.0, 0.0, $size, $size)
    } else {
        $backgroundPath = New-RoundedRectanglePath -X 0.0 -Y 0.0 -Width $size -Height $size -Radius ($size * 0.22)
    }
    $backgroundBrush = [System.Drawing.Drawing2D.PathGradientBrush]::new($backgroundPath)
    $backgroundBrush.CenterColor = $colorBackgroundCenter
    $backgroundBrush.SurroundColors = [System.Drawing.Color[]]@($colorBackground)
    $graphics.FillPath($backgroundBrush, $backgroundPath)

    # Thin cyan ring, outer radius 34.5 design units, 2.8 design units thick.
    $ringOuter = 34.5
    $ringThickness = 2.8
    $ringLeft = (54.0 - $ringOuter) * $scale
    $ringTop = (54.0 - $ringOuter) * $scale
    $ringSide = ($ringOuter * 2.0) * $scale
    $ringRect = [System.Drawing.RectangleF]::new([float]$ringLeft, [float]$ringTop, [float]$ringSide, [float]$ringSide)
    $ringBrush = [System.Drawing.Drawing2D.LinearGradientBrush]::new($ringRect, $colorRingStart, $colorRingEnd, [float]45.0)
    $ringPen = [System.Drawing.Pen]::new($ringBrush, [float]($ringThickness * $scale))
    $graphics.DrawEllipse($ringPen, $ringRect)

    # Six swept impeller blades.
    $center = [float]($size / 2.0)
    for ($i = 0; $i -lt 6; $i++) {
        $rotation = [float]($i * 60.0)
        $bladePath = New-BladePath -Center $center -Scale $scale -RotationDegrees $rotation

        $angle = (($rotation - 50.0) * [Math]::PI) / 180.0
        $tipPoint = [System.Drawing.PointF]::new(
            [float]($center + 25.0 * $scale * [Math]::Cos($angle)),
            [float]($center + 25.0 * $scale * [Math]::Sin($angle)))
        $bladeBrush = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
            [System.Drawing.PointF]::new($center, $center),
            $tipPoint,
            $colorRingEnd,
            $colorRingStart)
        $graphics.FillPath($bladeBrush, $bladePath)

        $bladeBrush.Dispose()
        $bladePath.Dispose()
    }

    # Hub drawn on top of the blade roots.
    $hubRadius = 6.4
    $hubRect = [System.Drawing.RectangleF]::new(
        [float]($center - $hubRadius * $scale),
        [float]($center - $hubRadius * $scale),
        [float]($hubRadius * 2.0 * $scale),
        [float]($hubRadius * 2.0 * $scale))
    $hubFill = [System.Drawing.SolidBrush]::new($colorBackground)
    $hubPen = [System.Drawing.Pen]::new($colorRingStart, [float](1.6 * $scale))
    $graphics.FillEllipse($hubFill, $hubRect)
    $graphics.DrawEllipse($hubPen, $hubRect)

    $graphics.Dispose()
    $backgroundPath.Dispose()
    $backgroundBrush.Dispose()
    $ringBrush.Dispose()
    $ringPen.Dispose()
    $hubFill.Dispose()
    $hubPen.Dispose()
    return $bitmap
}

function Save-ScaledPng {
    param(
        [System.Drawing.Bitmap]$Master,
        [int]$Size,
        [string]$Path
    )

    $directory = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $directory -PathType Container)) {
        New-Item -ItemType Directory -Force -Path $directory | Out-Null
    }

    $bitmap = [System.Drawing.Bitmap]::new($Size, $Size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    $graphics.CompositingMode = [System.Drawing.Drawing2D.CompositingMode]::SourceCopy
    $graphics.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $graphics.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $graphics.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::Half
    $graphics.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality

    $attributes = [System.Drawing.Imaging.ImageAttributes]::new()
    $attributes.SetWrapMode([System.Drawing.Drawing2D.WrapMode]::TileFlipXY)
    $destination = [System.Drawing.Rectangle]::new(0, 0, $Size, $Size)
    $graphics.DrawImage(
        $Master,
        $destination,
        0,
        0,
        $Master.Width,
        $Master.Height,
        [System.Drawing.GraphicsUnit]::Pixel,
        $attributes)

    $bitmap.Save($Path, [System.Drawing.Imaging.ImageFormat]::Png)

    $attributes.Dispose()
    $graphics.Dispose()
    $bitmap.Dispose()
}

$densities = [ordered]@{
    'mdpi'    = 48
    'hdpi'    = 72
    'xhdpi'   = 96
    'xxhdpi'  = 144
    'xxxhdpi' = 192
}

$squareMaster = New-IconMaster -Round $false
$roundMaster = New-IconMaster -Round $true

try {
    foreach ($entry in $densities.GetEnumerator()) {
        $density = $entry.Key
        $pixels = $entry.Value
        $densityDir = Join-Path $resRoot ("mipmap-" + $density)

        $squarePath = Join-Path $densityDir 'ic_launcher.png'
        $roundPath = Join-Path $densityDir 'ic_launcher_round.png'

        Save-ScaledPng -Master $squareMaster -Size $pixels -Path $squarePath
        Save-ScaledPng -Master $roundMaster -Size $pixels -Path $roundPath

        Write-Output ("rendered {0}x{0}: {1}" -f $pixels, $squarePath)
        Write-Output ("rendered {0}x{0}: {1}" -f $pixels, $roundPath)
    }
}
finally {
    $squareMaster.Dispose()
    $roundMaster.Dispose()
}

Write-Output 'Aluro Fan launcher icons rendered.'
