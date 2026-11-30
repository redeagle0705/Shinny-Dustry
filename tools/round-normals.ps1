param([switch]$Turrets, [string]$Out2 = "", [string]$Orig = "", [Parameter(Mandatory)][string]$Raw, [string]$Assets = (Join-Path $PSScriptRoot '..\mod\assets'))
# Usage: tools\round-normals.ps1 -Raw <folder of the game's raw sprites (assets-raw layout)> [-Turrets]
# Round normals: conduit tubes, the reinforced conduit's liquid window, and domes under the turrets' liquid sprites.
# Normal map colour: red = right, green = up (towards the top of the image), blue = towards the viewer; 128 = 0.
Add-Type -AssemblyName System.Drawing

function Encode([double]$nx, [double]$ny, [double]$nz){
    $r = [int][Math]::Round(128 + 127 * $nx); $g = [int][Math]::Round(128 + 127 * $ny); $b = [int][Math]::Round(128 + 127 * $nz)
    return [Drawing.Color]::FromArgb(255, [Math]::Max(0,[Math]::Min(255,$r)), [Math]::Max(0,[Math]::Min(255,$g)), [Math]::Max(0,[Math]::Min(255,$b)))
}

# Tube: from the middle of the tile out to every open side. The distance to that centre line is taken as a SMOOTH minimum
# over the arms, so where two arms meet the surface rounds over instead of folding into a valley along the diagonals
# (the plain nearest arm made "the joint look dented in the middle"). The lean is the slope of a circular cross-section.
function ArmDistance([double]$px, [double]$py, $arms){
    # Opposite arms are one straight pipe: a line right through. Each arm counts only for points in front of where it
    # starts (behind it, it would round off the closed side of a T); where no arm does (the outside of a bend), the
    # distance is from the middle of the tile - the round back of the elbow.
    $lines = @()
    $h = @($arms | ? { $_[1] -eq 0 }); $v = @($arms | ? { $_[0] -eq 0 })
    if($h.Count -eq 2){ $lines += ,@(-16.0, 0.0, 16.0, 0.0) } elseif($h.Count -eq 1){ $lines += ,@(0.0, 0.0, ($h[0][0] * 16.0), 0.0) }
    if($v.Count -eq 2){ $lines += ,@(0.0, -16.0, 0.0, 16.0) } elseif($v.Count -eq 1){ $lines += ,@(0.0, 0.0, 0.0, ($v[0][1] * 16.0)) }
    $ds = @()
    foreach($l in $lines){
        $ex = $l[2] - $l[0]; $ey = $l[3] - $l[1]
        $t = (($px - $l[0]) * $ex + ($py - $l[1]) * $ey) / ($ex * $ex + $ey * $ey)
        if($t -lt 0.0){ continue }
        $t = [Math]::Min(1.0, $t)
        $dx = $px - $l[0] - $ex * $t; $dy = $py - $l[1] - $ey * $t
        $ds += [Math]::Sqrt($dx * $dx + $dy * $dy)
    }
    if($ds.Count -eq 0){ return [Math]::Sqrt($px * $px + $py * $py) }
    $d = $ds[0]; $k = 9.0
    for($i = 1; $i -lt $ds.Count; $i++){
        $e = $ds[$i]; $hh = [Math]::Max($k - [Math]::Abs($d - $e), 0.0) / $k
        $d = [Math]::Min($d, $e) - $hh * $hh * $k * 0.25
    }
    return [Math]::Max($d, 0.0)
}function TubeNormal([double]$px, [double]$py, $arms, [double]$R){
    $d = ArmDistance $px $py $arms
    $q = 0.25
    $gx = ((ArmDistance ($px + $q) $py $arms) - (ArmDistance ($px - $q) $py $arms)) / (2 * $q)
    $gy = ((ArmDistance $px ($py + $q) $arms) - (ArmDistance $px ($py - $q) $arms)) / (2 * $q)
    $gl = [Math]::Sqrt($gx * $gx + $gy * $gy)
    if($gl -lt 1e-6 -or $d -lt 1e-6){ return Encode 0 0 1 }
    $s = [Math]::Min($d / $R, 0.96)
    return Encode ($gx / $gl * $s) ($gy / $gl * $s) ([Math]::Sqrt(1 - $s * $s))
}
function OpenArms($sprite){
    $arms = @()
    if($sprite.GetPixel(0, 16).A -lt 128){ $arms += ,@(-1, 0) }
    if($sprite.GetPixel(31, 16).A -lt 128){ $arms += ,@(1, 0) }
    if($sprite.GetPixel(16, 0).A -lt 128){ $arms += ,@(0, 1) }      # top of the image = up
    if($sprite.GetPixel(16, 31).A -lt 128){ $arms += ,@(0, -1) }
    return ,$arms
}

if(-not $Turrets){
$cond = "$Raw\blocks\liquid\conduits"; $out = $(if($Out2){$Out2}else{"$Assets\normals\blocks\liquid\conduits"}); $src = $(if($Orig){$Orig}else{$out})
foreach($i in 0..4){
    # plain conduit: the maker's own drawing of the rails stays (from $src); only the channel between them - where the
    # sprite is clear or holds its white highlight - becomes a tube as wide as that channel (16 pixels: radius 8.5), so it
    # curves right up to the rails instead of a gentle slope under them ("the rails look laid over the pipe")
    $sp = [Drawing.Bitmap]::FromFile("$cond\conduit-top-$i.png"); $arms = OpenArms $sp
    $old = [Drawing.Bitmap]::FromFile("$src\conduit-top-$i.png"); $map = New-Object Drawing.Bitmap $old; $old.Dispose(); $filled = 0
    for($y = 0; $y -lt 32; $y++){ for($x = 0; $x -lt 32; $x++){
        $s = $sp.GetPixel($x, $y)
        $channel = $s.A -lt 128 -or ($s.R -gt 240 -and $s.G -gt 240 -and $s.B -gt 240)
        if($channel -and (ArmDistance ($x + 0.5 - 16) (16 - ($y + 0.5)) $arms) -le 9){ $map.SetPixel($x, $y, (TubeNormal ($x + 0.5 - 16) (16 - ($y + 0.5)) $arms 8.5)); $filled++ }
    } }
    $sp.Dispose(); $map.Save("$out\conduit-top-$i.png", [Drawing.Imaging.ImageFormat]::Png); $map.Dispose()
    "conduit-top-$i arms " + (($arms | % { "($($_[0]),$($_[1]))" }) -join ' ') + ", channel $filled px"
    # reinforced: only the liquid window (where the map is empty, or still holds the sprite's white highlight), a narrower tube
    $sp = [Drawing.Bitmap]::FromFile("$cond\reinforced-conduit-top-$i.png"); $arms = OpenArms $sp
    $old = [Drawing.Bitmap]::FromFile("$src\reinforced-conduit-top-$i.png"); $map = New-Object Drawing.Bitmap $old
    $old.Dispose(); $filled = 0
    for($y = 0; $y -lt 32; $y++){ for($x = 0; $x -lt 32; $x++){
        $s = $sp.GetPixel($x, $y); $n = $map.GetPixel($x, $y)
        $window = $s.A -lt 128 -or ($s.R -gt 240 -and $s.G -gt 240 -and $s.B -gt 240)
        $empty = $n.A -lt 128 -or ($n.R -gt 250 -and $n.G -gt 250 -and $n.B -gt 250)
        # (only near the centre line: not the empty corner outside a bend)
        if($window -and $empty -and (ArmDistance ($x + 0.5 - 16) (16 - ($y + 0.5)) $arms) -le 12){ $map.SetPixel($x, $y, (TubeNormal ($x + 0.5 - 16) (16 - ($y + 0.5)) $arms 9.5)); $filled++ }
    } }
    $sp.Dispose(); $map.Save("$out\reinforced-conduit-top-$i.png", [Drawing.Imaging.ImageFormat]::Png); $map.Dispose()
    "reinforced-conduit-top-$i filled $filled"
}
}

# Turret liquid (-Turrets): a dome over each patch of liquid, its height from how far in from the patch's edge (a quarter
# circle across the patch), smoothed so a diamond does not keep the creases of its diagonals.
function Dome($liquidPath, $mapPath){
    $l = [Drawing.Bitmap]::FromFile($liquidPath); $wid = $l.Width; $hgt = $l.Height
    $in = New-Object 'bool[,]' $wid, $hgt
    for($y = 0; $y -lt $hgt; $y++){ for($x = 0; $x -lt $wid; $x++){ $in[$x, $y] = $l.GetPixel($x, $y).A -ge 128 } }
    $l.Dispose()
    $dist = New-Object 'double[,]' $wid, $hgt; $deep = 0.0
    for($y = 0; $y -lt $hgt; $y++){ for($x = 0; $x -lt $wid; $x++){
        if(-not $in[$x, $y]){ continue }
        $best = 1e9
        for($r = 1; $r -lt 16; $r++){
            if(($r - 1) -ge [Math]::Sqrt($best)){ break }
            for($yy = $y - $r; $yy -le $y + $r; $yy++){ for($xx = $x - $r; $xx -le $x + $r; $xx++){
                if([Math]::Max([Math]::Abs($xx - $x), [Math]::Abs($yy - $y)) -ne $r){ continue }
                $outside = ($xx -lt 0) -or ($yy -lt 0) -or ($xx -ge $wid) -or ($yy -ge $hgt)
                if(-not $outside){ $outside = -not $in[$xx, $yy] }
                if($outside){ $dd = ($xx - $x) * ($xx - $x) + ($yy - $y) * ($yy - $y); if($dd -lt $best){ $best = $dd } }
            } }
        }
        $v = [Math]::Sqrt($best) - 0.5; $dist[$x, $y] = $v; if($v -gt $deep){ $deep = $v }
    } }
    $field = New-Object 'double[,]' $wid, $hgt
    for($y = 0; $y -lt $hgt; $y++){ for($x = 0; $x -lt $wid; $x++){
        if(-not $in[$x, $y]){ continue }
        $u = [Math]::Min(($dist[$x, $y]) / $deep, 1.0)
        $field[$x, $y] = $deep * [Math]::Sqrt(1 - (1 - $u) * (1 - $u))
    } }
    foreach($pass in 1..3){
        $smooth = New-Object 'double[,]' $wid, $hgt
        for($y = 0; $y -lt $hgt; $y++){ for($x = 0; $x -lt $wid; $x++){
            if(-not $in[$x, $y]){ continue }
            $sum = 0.0; $c = 0
            for($yy = $y - 1; $yy -le $y + 1; $yy++){ for($xx = $x - 1; $xx -le $x + 1; $xx++){ if($xx -ge 0 -and $yy -ge 0 -and $xx -lt $wid -and $yy -lt $hgt){ $sum += $field[$xx, $yy]; $c++ } } }
            $smooth[$x, $y] = $sum / $c
        } }
        $field = $smooth
    }
    $old = [Drawing.Bitmap]::FromFile($mapPath); $map = New-Object Drawing.Bitmap $old; $old.Dispose(); $count = 0
    for($y = 0; $y -lt $hgt; $y++){ for($x = 0; $x -lt $wid; $x++){
        if(-not $in[$x, $y]){ continue }
        $right = 0.0; $left = 0.0; $up = 0.0; $down = 0.0
        if($x + 1 -lt $wid){ $right = $field[($x + 1), $y] }
        if($x -gt 0){ $left = $field[($x - 1), $y] }
        if($y -gt 0){ $up = $field[$x, ($y - 1)] }
        if($y + 1 -lt $hgt){ $down = $field[$x, ($y + 1)] }
        $gx = ($right - $left) / 2; $gy = ($up - $down) / 2   # up = towards row 0
        $len = [Math]::Sqrt($gx * $gx + $gy * $gy + 1)
        $map.SetPixel($x, $y, (Encode (-$gx / $len) (-$gy / $len) (1 / $len))); $count++
    } }
    $map.Save($mapPath, [Drawing.Imaging.ImageFormat]::Png); $map.Dispose()
    "{0}: dome over {1} px (deepest {2:N1} px in)" -f (Split-Path $mapPath -Leaf), $count, $deep
}
if($Turrets){
    Dome "$Raw\blocks\turrets\wave-liquid.png" "$Assets\normals\blocks\turrets\wave.png"
    Dome "$Raw\blocks\turrets\tsunami-liquid.png" "$Assets\normals\blocks\turrets\tsunami.png"
    Dome "$Raw\blocks\turrets\sublimate\sublimate-liquid.png" "$Assets\normals\blocks\turrets\sublimate\sublimate.png"
}