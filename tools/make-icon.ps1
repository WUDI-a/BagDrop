Add-Type -AssemblyName System.Drawing
$ErrorActionPreference = 'Stop'

$outDir = Join-Path $PSScriptRoot '..\PC\BagDrop.Desktop\Resources'
if (!(Test-Path $outDir)) { New-Item -ItemType Directory -Path $outDir | Out-Null }

$bmp = New-Object System.Drawing.Bitmap(256, 256, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$g.Clear([System.Drawing.Color]::Transparent)

# rounded square
$rect = New-Object System.Drawing.RectangleF(10, 10, 236, 236)
$r = 58.0
$d = $r * 2
$path = New-Object System.Drawing.Drawing2D.GraphicsPath
$path.AddArc($rect.X, $rect.Y, $d, $d, 180, 90)
$path.AddArc($rect.Right - $d, $rect.Y, $d, $d, 270, 90)
$path.AddArc($rect.Right - $d, $rect.Bottom - $d, $d, $d, 0, 90)
$path.AddArc($rect.X, $rect.Bottom - $d, $d, $d, 90, 90)
$path.CloseFigure()

$c1 = [System.Drawing.Color]::FromArgb(255, 0x5E, 0x9C, 0xF8)
$c2 = [System.Drawing.Color]::FromArgb(255, 0x2A, 0x55, 0xCE)
$brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush($rect, $c1, $c2, 90.0)
$g.FillPath($brush, $path)

# white download arrow
$pen = New-Object System.Drawing.Pen([System.Drawing.Color]::White, 19)
$pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
$pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
$pen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
$g.DrawLine($pen, 128, 62, 128, 132)
$head = [System.Drawing.PointF[]]@(
    (New-Object System.Drawing.PointF(98, 108)),
    (New-Object System.Drawing.PointF(128, 138)),
    (New-Object System.Drawing.PointF(158, 108))
)
$g.DrawLines($pen, $head)

# tray
$pen2 = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(210, 255, 255, 255), 17)
$pen2.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
$pen2.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
$pen2.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
$tray = [System.Drawing.PointF[]]@(
    (New-Object System.Drawing.PointF(74, 166)),
    (New-Object System.Drawing.PointF(74, 184)),
    (New-Object System.Drawing.PointF(182, 184)),
    (New-Object System.Drawing.PointF(182, 166))
)
$g.DrawLines($pen2, $tray)
$g.Dispose()

$sizes = @(16, 32, 48, 64, 128, 256)
$png = @{}
foreach ($s in $sizes) {
    $small = New-Object System.Drawing.Bitmap($s, $s, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $gg = [System.Drawing.Graphics]::FromImage($small)
    $gg.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $gg.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $gg.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $gg.DrawImage($bmp, 0, 0, $s, $s)
    $gg.Dispose()
    $ms = New-Object System.IO.MemoryStream
    $small.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    $png[$s] = $ms.ToArray()
    $ms.Dispose()
}

$outFile = Join-Path $outDir 'app.ico'
$fs = [System.IO.File]::Create($outFile)
$bw = New-Object System.IO.BinaryWriter($fs)
$bw.Write([UInt16]0)
$bw.Write([UInt16]1)
$bw.Write([UInt16]$sizes.Count)
$offset = 6 + 16 * $sizes.Count
foreach ($s in $sizes) {
    $len = $png[$s].Length
    if ($s -ge 256) { $dim = 0 } else { $dim = $s }
    $bw.Write([Byte]$dim)
    $bw.Write([Byte]$dim)
    $bw.Write([Byte]0)
    $bw.Write([Byte]0)
    $bw.Write([UInt16]1)
    $bw.Write([UInt16]32)
    $bw.Write([UInt32]$len)
    $bw.Write([UInt32]$offset)
    $offset += $len
}
foreach ($s in $sizes) { $bw.Write($png[$s]) }
$bw.Flush()
$fs.Close()
$bmp.Save((Join-Path $outDir 'app_256.png'), [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()
Write-Output ("ICO written: " + (Get-Item $outFile).Length + " bytes")
