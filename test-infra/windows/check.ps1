# What the phone needs from a Windows computer, over its real SSH server. Every try has its own time limit.
$env:WSL_UTF8 = "1"
$me = "$env:USERNAME@127.0.0.1"
$opts = "-i `"$env:USERPROFILE\phone`" -o StrictHostKeyChecking=no -o BatchMode=yes -o LogLevel=ERROR"
$script:bad = 0
function Phone([string]$more, [byte[]]$in = @(), [int]$limit = 25, [string]$program = "ssh", [int]$typeAfter = 0) {
    $p = New-Object Diagnostics.Process
    $p.StartInfo = New-Object Diagnostics.ProcessStartInfo "$env:SystemRoot\System32\OpenSSH\$program.exe", "$opts $more"
    $i = $p.StartInfo; $i.UseShellExecute = $false
    $i.RedirectStandardInput = $i.RedirectStandardOutput = $i.RedirectStandardError = $true
    [void]$p.Start()
    $buf = New-Object IO.MemoryStream
    $copy = $p.StandardOutput.BaseStream.CopyToAsync($buf); $err = $p.StandardError.ReadToEndAsync()
    if ($typeAfter) { Start-Sleep $typeAfter }         # somebody at a terminal: input stays open
    if ($in.Length) { $p.StandardInput.BaseStream.Write($in, 0, $in.Length) }
    if ($typeAfter) { $p.StandardInput.BaseStream.Flush() } else { $p.StandardInput.Close() }
    $done = $p.WaitForExit($limit * 1000)
    if (-not $done) { $p.Kill() }
    [void]$copy.Wait(3000)
    [pscustomobject]@{ Code = $(if ($done) { $p.ExitCode } else { "TIME LIMIT" }); Bytes = $buf.ToArray()
        Text = [Text.Encoding]::UTF8.GetString($buf.ToArray()).Replace("`r", "").Trim(); Err = $(if ($done) { $err.Result.Trim() }) }
}
function Check([string]$what, [bool]$ok, $seen) {
    if ($ok) { "  ok: $what" } else { $script:bad++; "  FAILED: $what; seen: $($seen | ConvertTo-Json -Compress -Depth 2 | ForEach-Object { $_.Substring(0, [Math]::Min(900, $_.Length)) })" }
}
$utf8 = New-Object Text.UTF8Encoding $false
$r = Phone "$me `"echo `$(id -un) `$PWD `$LANG; exit 7`""
Check "a command runs in Linux and its exit code arrives" ($r.Code -eq 7 -and $r.Text -like "dev /home/dev *UTF-8") $r
$r = Phone "$me `"echo 'a%PATH%b' 'c^d' 'g&h|i' '`$HOME' grün`""
Check "special characters arrive unchanged" ($r.Text -eq "a%PATH%b c^d g&h|i `$HOME gr$([char]0xFC)n") $r
$r = Phone "$me `"/home/dev/nope`""
Check "a missing program is 127" ($r.Code -eq 127) $r
foreach ($n in 5000, 12000, 25000) {
    $r = Phone "$me `"printf %s $('x' * $n) | wc -c`""
    Check "a command of $n characters" ($r.Text -eq "$n") @{ Code = $r.Code; Text = $r.Text; Err = $r.Err }
}
$big = New-Object byte[] 3000000; (New-Object Random 1).NextBytes($big)
$md5 = [BitConverter]::ToString([Security.Cryptography.MD5]::Create().ComputeHash($big)).Replace("-", "").ToLower()
$r = Phone "$me `"cat > b; md5sum < b`"" $big
Check "3 MB in, unchanged" ($r.Text -like "$md5*") $r
$r = Phone "$me `"cat b`""
Check "3 MB out, unchanged" ($r.Bytes.Length -eq $big.Length -and [BitConverter]::ToString([Security.Cryptography.MD5]::Create().ComputeHash($r.Bytes)).Replace("-", "").ToLower() -eq $md5) @{ Code = $r.Code; Length = $r.Bytes.Length }
$r = Phone "-tt $me `"stty size; tty; echo T=`$TERM; read x; echo got `$x`"" $utf8.GetBytes("hallo`r") -typeAfter 4
Check "a terminal" ($r.Text -match "/dev/pts/" -and $r.Text -match "T=xterm" -and $r.Text -match "got hallo") $r
[IO.File]::WriteAllText("$PWD\batch", "pwd`nget b b.back`nput b.back c`nls`n")
$r = Phone "-b `"$PWD\batch`" $me" @() 30 "sftp"
$same = (Test-Path b.back) -and (Get-FileHash -Algorithm MD5 b.back).Hash.ToLower() -eq $md5
$sum = Phone "$me `"md5sum < c`""
Check "files over SFTP, from the Linux home" ($same -and $r.Text -match "/home/dev" -and $sum.Text -like "$md5*") $r
# What the helper's "serve" relies on: its input ends when the phone is gone.
$i = New-Object Diagnostics.ProcessStartInfo "$env:SystemRoot\System32\OpenSSH\ssh.exe", "$opts $me `"exec -a waiting cat`""
$i.UseShellExecute = $false; $i.RedirectStandardInput = $true
$p = [Diagnostics.Process]::Start($i)
Start-Sleep 5
$there = Phone "$me `"pgrep -f ^waiting || echo none`""
$p.Kill()
Start-Sleep 3
$r = Phone "$me `"pgrep -f ^waiting || echo ended`""
Check "a lost connection ends the input of its command" ($there.Text -match "^\d+$" -and $r.Text -eq "ended") @{ Before = $there.Text; After = $r.Text }
$r = Phone "$me `"cd /mnt/c/Windows/System32; ./whoami.exe /groups; ./whoami.exe /priv; ./net.exe session >/dev/null 2>&1 && echo ADMIN; echo end`""
$groups = @($r.Text -split "`n" | Where-Object { $_ -match "S-1-5-32-544" })
Check "what runs there has no administrator's rights in Windows" ($groups.Count -eq 1 -and $groups[0] -match "deny only" -and $r.Text -cnotmatch "ADMIN$|ADMIN\n|SeDebugPrivilege|SeImpersonatePrivilege|SeTakeOwnership" -and $r.Text -match "end$") $r.Text.Substring([Math]::Max(0, $r.Text.Length - 800))
Check "the task that holds the Linux asks for no more either" ((Get-ScheduledTask Leitstand).Principal.RunLevel -eq "Limited") ""
$t = Measure-Command { 1..5 | ForEach-Object { [void](Phone "$me true") } }
Check "one command in under 1.5 s (is $([Math]::Round($t.TotalSeconds / 5, 2)) s)" ($t.TotalSeconds / 5 -lt 1.5) $t.TotalSeconds
exit $script:bad
