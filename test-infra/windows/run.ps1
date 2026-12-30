param([Parameter(Mandatory)][string]$Part)
$env:WSL_UTF8 = "1"
$key = (Get-Content "$env:USERPROFILE\phone.pub" -Raw).Trim()
$phone = @("-i", "$env:USERPROFILE\phone", "-o", "StrictHostKeyChecking=no", "-o", "BatchMode=yes", "-o", "LogLevel=ERROR", "$env:USERNAME@127.0.0.1")
$keys = "C:\ProgramData\ssh\administrators_authorized_keys"
function Fail([string]$why) { "FAILED: $why"; exit 1 }
# As the user does it: piped into iex, in the PowerShell that every Windows has (5.1), or in the new one.
function Install([string]$program = "powershell", [string]$before = "") {
    & $program -NoProfile -ExecutionPolicy Bypass -Command "`$env:LEITSTAND_KEY='$key'; `$env:LEITSTAND_RELEASE_URL='file:///rel'; $before; Get-Content -Raw rel/install.ps1 | iex"
    if ($LASTEXITCODE -ne 0) { Fail "install.ps1 ended with $LASTEXITCODE" }
}
switch ($Part) {
    "check" {
        # A folder another user made beforehand is refused.
        [IO.Directory]::CreateDirectory("C:\ProgramData\Leitstand") | Out-Null
        icacls C:\ProgramData\Leitstand /setowner "*S-1-5-32-545" | Out-Null
        powershell -NoProfile -ExecutionPolicy Bypass -Command "`$env:LEITSTAND_KEY='$key'; `$env:LEITSTAND_RELEASE_URL='file:///rel'; Get-Content -Raw rel/install.ps1 | iex" 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0 -or (Get-ChildItem C:\ProgramData\Leitstand)) { Fail "a folder of somebody else was used" }
        Remove-Item C:\ProgramData\Leitstand
        "  ok: a folder that somebody else made is not used"
        Stop-Service sshd; Set-Service sshd -StartupType Manual        # there, but never used
        Install
        if (-not (& "$env:SystemRoot\System32\OpenSSH\sshd.exe" -T -C "user=$env:USERNAME,host=x,addr=127.0.0.1" | Select-String "^passwordauthentication no")) { Fail "passwords are let in" }
        ./test-infra/windows/check.ps1; $rc = $LASTEXITCODE
        $before = @(Get-Content $keys).Count
        Install pwsh
        if (@(Get-Content $keys).Count -ne $before) { Fail "a second run must not add the key again" }
        ssh @phone '"$HOME/.local/bin/leitstand-iterm" --version'
        if ($LASTEXITCODE) { Fail "no way in after the second run" }
        [IO.File]::AppendAllText($keys, "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIPlaceholderPlaceholderPlaceholderPlacehold other`n")
        Install powershell '$env:LEITSTAND_UNINSTALL=1'
        if ((Get-Content $keys -Raw) -match "phone" -or (Get-Content $keys -Raw) -notmatch "other") { Fail "uninstall: only our key line goes" }
        if ((Test-Path C:\ProgramData\Leitstand) -or (Get-ScheduledTask Leitstand -ErrorAction SilentlyContinue)) { Fail "uninstall left something on Windows" }
        wsl -d Ubuntu-24.04 -e sh -c "! ls -d ~/.local/share/leitstand ~/.local/bin/leitstand-* 2>/dev/null"
        if ($LASTEXITCODE) { Fail "uninstall left something in WSL" }
        "  ok: installed twice, uninstalled without a trace"
        exit $rc
    }
    "check-powershell-login" {
        New-ItemProperty -Path HKLM:\SOFTWARE\OpenSSH -Name DefaultShell -Value "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Force | Out-Null
        Install pwsh
        ./test-infra/windows/check.ps1; exit $LASTEXITCODE
    }
    "end-to-end" {
        Install
        Set-NetFirewallRule -Name OpenSSH-Server-In-TCP -Profile Any -Enabled True      # WSL's network counts as public
        # The same run as on every Linux; its SSH comes in through Windows.
        wsl -d Ubuntu-24.04 --cd "~" -e sh -c "E2E_HOST='-i /home/dev/.ssh/phone -o BatchMode=yes $env:USERNAME@'`$(ip route show default | cut -d' ' -f3) PATH=`$HOME/.local/bin:`$PATH timeout 400 python3 /rel/e2e.py"
        exit $LASTEXITCODE
    }
    "stays-alive" {
        Install
        ssh @phone 'cat /proc/sys/kernel/random/boot_id > boot; tmux new-session -d "sleep 900"'
        Start-Sleep 90
        wsl -l -v; Get-ScheduledTaskInfo Leitstand | Format-List LastTaskResult
        ssh @phone 'cmp boot /proc/sys/kernel/random/boot_id && pgrep -x sleep -a | grep 900'
        if ($LASTEXITCODE) { Fail "Windows ended the Linux while nobody was connected" }
        "  ok: Linux and what runs in it stay without a connection"
        wsl --shutdown; Start-Sleep 5
        ssh @phone 'cmp -s boot /proc/sys/kernel/random/boot_id && echo same || echo new'
        if ($LASTEXITCODE) { Fail "no way in after WSL was shut down" }
        ssh @phone 'ls /mnt/c/Windows/explorer.exe'
        if ($LASTEXITCODE) { Fail "the Windows drives are missing after a restart" }
        "" | ssh @phone '"$HOME/.local/bin/leitstand-iterm" serve' | Select-Object -First 1     # what the app does on connecting
        for ($i = 0; $i -lt 20 -and -not (wsl -e pgrep -f "sleep infinity"); $i++) { Start-Sleep 1 }
        if ($i -ge 20) { Get-ScheduledTaskInfo Leitstand; Fail "nothing holds the Linux after a shutdown of WSL" }
        "  ok: after a shutdown of WSL the phone gets in, and it is held again after $i s"
    }
    "fresh-ssh-server" {
        Stop-Service sshd; Remove-WindowsCapability -Online -Name "OpenSSH.Server~~~~0.0.1.0" | Out-Null
        Remove-Item -Recurse -Force C:\ProgramData\ssh -ErrorAction SilentlyContinue
        Remove-NetFirewallRule -Name OpenSSH-Server-In-TCP -ErrorAction SilentlyContinue
        if (Get-Service sshd -ErrorAction SilentlyContinue) { "note: the service is still there"; Get-Service sshd }
        Install
        ssh @phone 'id -un'
        if ($LASTEXITCODE) { Fail "no way in" }
        & "$env:SystemRoot\System32\OpenSSH\sshd.exe" -T -C "user=$env:USERNAME,host=x,addr=127.0.0.1" | Select-String "^passwordauthentication|^authorizedkeysfile"
        Get-NetFirewallRule -Name OpenSSH-Server-In-TCP | Format-List Name, Enabled, Profile
        "StartType: $((Get-Service sshd).StartType)"
    }
}
