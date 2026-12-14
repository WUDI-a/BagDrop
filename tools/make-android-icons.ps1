Add-Type -AssemblyName System.Drawing
$ErrorActionPreference = 'Stop'

$root = Join-Path $PSScriptRoot '..\Android\app\res'

function New-Icon([int]$size) {
    $bmp = New-Object System.Drawing.Bitmap($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.Clear([System.Drawing.Color]::Transparent)

    $s = $size / 256.0
    $inset = 10 * $s
    $rect = New-Object System.Drawing.RectangleF($inset, $inset, ($size - 2 * $inset), ($size - 2 * $inset))
    $d = 116 * $s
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

    $w = [Math]::Max(1.6, 19 * $s)
    $pen = New-Object System.Drawing.Pen([System.Drawing.Color]::White, $w)
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
    $g.DrawLine($pen, (128 * $s), (62 * $s), (128 * $s), (132 * $s))
    $head = [System.Drawing.PointF[]]@(
        (New-Object System.Drawing.PointF((98 * $s), (108 * $s))),
        (New-Object System.Drawing.PointF((128 * $s), (138 * $s))),
        (New-Object System.Drawing.PointF((158 * $s), (108 * $s)))
    )
    $g.DrawLines($pen, $head)

    $pen2 = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(210, 255, 255, 255), ([Math]::Max(1.2, 17 * $s)))
    $pen2.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen2.EndCap = [System.Drawing.Drawing2D.LineCap]::Round
    $pen2.LineJoin = [System.Drawing.Drawing2D.LineJoin]::Round
    $tray = [System.Drawing.PointF[]]@(
        (New-Object System.Drawing.PointF((74 * $s), (166 * $s))),
        (New-Object System.Drawing.PointF((74 * $s), (184 * $s))),
        (New-Object System.Drawing.PointF((182 * $s), (184 * $s))),
        (New-Object System.Drawing.PointF((182 * $s), (166 * $s)))
    )
    $g.DrawLines($pen2, $tray)
    $g.Dispose()
    return $bmp
}

$targets = @(
    @{ dir = 'mipmap-mdpi'; size = 48 },
    @{ dir = 'mipmap-hdpi'; size = 72 },
    @{ dir = 'mipmap-xhdpi'; size = 96 },
    @{ dir = 'mipmap-xxhdpi'; size = 144 },
    @{ dir = 'mipmap-xxxhdpi'; size = 192 }
)

foreach ($t in $targets) {
    $dir = Join-Path $root $t.dir
    if (!(Test-Path $dir)) { New-Item -ItemType Directory -Path $dir | Out-Null }
    $bmp = New-Icon $t.size
    $file = Join-Path $dir 'ic_launcher.png'
    $bmp.Save($file, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Output ("wrote " + $file + " " + $t.size)
}
