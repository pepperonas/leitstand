# Set up a Windows computer for Leitstand: agents run in WSL (the Linux inside Windows), the phone comes in
# through Windows' own SSH server and lands in that Linux. In PowerShell, started as administrator:
#
#   irm https://github.com/pepperonas/leitstand/releases/latest/download/install.ps1 | iex
#
# Run it again to update or to add another phone. Remove it with $env:LEITSTAND_UNINSTALL=1 set before the
# same command. It changes, on Windows: the SSH server (installed, started, firewall rule), one line per phone
# in its key file, the folder C:\ProgramData\Leitstand and the scheduled task "Leitstand". In WSL: tmux,
# python3, curl and the SFTP server if they are missing, and the helper (see install.sh).
#
# ASCII only, and Windows PowerShell 5.1 must run it: it is piped into iex without a byte order mark.

function Install-Leitstand {
    param(
        [string]$PublicKey = $env:LEITSTAND_KEY,          # else asked for
        [string]$Distro = $env:LEITSTAND_DISTRO,          # else WSL's default one
        [string]$Release = $env:LEITSTAND_RELEASE_URL,
        [switch]$Uninstall = [bool]$env:LEITSTAND_UNINSTALL
    )
    $ErrorActionPreference = "Stop"
    $env:WSL_UTF8 = "1"                                   # else wsl.exe answers in UTF-16
    if (-not $Release) { $Release = "https://github.com/pepperonas/leitstand/releases/latest/download" }
    $wsl = Join-Path $env:SystemRoot "System32\wsl.exe"
    $folder = Join-Path $env:ProgramData "Leitstand"      # no blank in it: OpenSSH hands it to cmd or PowerShell
    $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
    $entry = Join-Path $folder "$sid.cmd"
    $task = "Leitstand"

    function Say([string]$text) { Write-Host $text }
    function Stop-Here([string]$text) { throw "Leitstand: $text" }
    # A native program must not end the script by writing to stderr (PowerShell 5.1 makes that an error).
    function Run-Native([scriptblock]$what) {
        $ErrorActionPreference = "Continue"
        & $what
    }

    # Runs a sh script in the Linux. PowerShell 5.1 and 7 hand quotes to programs differently, so none are used.
    function Run-Linux([string]$as, [string]$script, [string]$arg) {
        $b64 = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes($script.Replace("`r", "") + "`n"))
        $run = 'f=$(mktemp) && echo $0 | base64 -d > $f && sh $f $1; r=$?; rm -f $f; exit $r'
        if ($as) { Run-Native { & $wsl -d $linux.Name -u $as --cd / -e sh -c $run $b64 $arg } }
        else { Run-Native { & $wsl -d $linux.Name --cd "~" -e sh -c $run $b64 $arg } }
    }

    $me = New-Object Security.Principal.WindowsPrincipal ([Security.Principal.WindowsIdentity]::GetCurrent())
    if (-not $me.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        Stop-Here "please start PowerShell with 'Run as administrator' and run the command again."
    }

    # ---- which Linux
    function Get-Distros {
        $root = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Lxss"
        if (-not (Test-Path $root)) { return }
        $default = (Get-ItemProperty $root).DefaultDistribution
        Get-ChildItem $root | ForEach-Object {
            $p = Get-ItemProperty $_.PSPath
            if ($p.DistributionName) {
                [pscustomobject]@{ Name = $p.DistributionName; Version = $p.Version; Default = ($_.PSChildName -eq $default) }
            }
        } | Where-Object { $_.Name -notmatch "^(docker-desktop|rancher-desktop|podman-)" }
    }
    $all = @(Get-Distros)
    $linux = $null
    if ($Distro) { $linux = $all | Where-Object { $_.Name -eq $Distro } | Select-Object -First 1 }
    else { $linux = $all | Sort-Object { -not $_.Default } | Select-Object -First 1 }

    # ---- the key file sshd reads for this user
    function Get-KeyFile {
        $keys = $null
        $sshd = Join-Path $env:SystemRoot "System32\OpenSSH\sshd.exe"
        if (Test-Path $sshd) {
            $out = Run-Native { & $sshd -T -C "user=$env:USERNAME,host=localhost,addr=127.0.0.1" 2>$null }
            $keys = $out | Where-Object { $_ -match "^authorizedkeysfile\s+(\S+)" } | ForEach-Object { $Matches[1] } | Select-Object -First 1
        }
        # An administrator's keys are in one common file unless sshd_config was changed.
        if (-not $keys) { $keys = "__PROGRAMDATA__/ssh/administrators_authorized_keys" }
        $keys = $keys.Replace("__PROGRAMDATA__", $env:ProgramData).Replace("%h", $env:USERPROFILE).Replace("/", "\")
        if (-not [IO.Path]::IsPathRooted($keys)) { $keys = Join-Path $env:USERPROFILE $keys }
        $keys
    }
    function Read-Keys([string]$file) { if (Test-Path $file) { @([IO.File]::ReadAllLines($file)) } else { @() } }
    function Write-Keys([string]$file, [string[]]$lines) {
        [IO.Directory]::CreateDirectory((Split-Path $file)) | Out-Null
        $new = "$file.leitstand"
        [IO.File]::WriteAllText($new, (($lines | Where-Object { $_.Trim() }) -join "`n") + "`n")
        # sshd ignores the file if anybody else may write to it. By number: the names are translated.
        $who = @("*S-1-5-32-544:F", "*S-1-5-18:F")
        if ($file -notlike "$env:ProgramData\*") { $who += "*${sid}:F" }
        Run-Native { & icacls.exe $new /inheritance:r /grant:r $who[0] /grant:r $who[1] | Out-Null }
        if ($who.Count -gt 2) { Run-Native { & icacls.exe $new /grant:r $who[2] | Out-Null } }
        if ($LASTEXITCODE -ne 0) { Remove-Item $new; Stop-Here "could not protect $file" }
        Move-Item -Force $new $file
    }

    if ($Uninstall) {
        $file = Get-KeyFile
        $old = Read-Keys $file
        $keep = @($old | Where-Object { -not $_.Contains($entry) })
        if ($keep.Count -ne $old.Count) { Write-Keys $file $keep }
        Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue
        if ($linux) {
            Run-Linux "" 'curl -fsSL "$1/install.sh" | sh -s -- --uninstall; rm -f ~/.local/bin/leitstand-login' $Release
        }
        Remove-Item -Force $entry -ErrorAction SilentlyContinue
        if ((Test-Path $folder) -and -not (Get-ChildItem $folder)) { Remove-Item $folder }
        Say "Leitstand is removed. WSL and the Windows SSH server stay as they are."
        return
    }

    if (-not $linux) {
        if ($Distro) { Stop-Here "there is no WSL Linux named '$Distro'. Here: $(($all | ForEach-Object Name) -join ', ')" }
        Say "Leitstand needs WSL, the Linux inside Windows. Installing it with Ubuntu ..."
        Run-Native { & $wsl --install }
        Say ""
        Say "Next: restart Windows if it asks for it, open 'Ubuntu' from the start menu once and choose a name and"
        Say "password there. Then run this command again."
        return
    }
    if ($linux.Version -ne 2) {
        Stop-Here "'$($linux.Name)' runs as WSL 1. Convert it first: wsl --set-version $($linux.Name) 2"
    }
    $name = $linux.Name
    # wsl.exe takes quotes around the name literally, so there are none below. WSL itself allows only these characters.
    if ($name -notmatch '^[A-Za-z0-9._-]+$') { Stop-Here "the name '$name' cannot be used here." }
    Say "Linux: $name"

    # ---- in WSL
    $user = Run-Native { & $wsl -d $name -e id -un }
    if ($LASTEXITCODE -ne 0) { Stop-Here "$name does not start: $user" }
    if ($user -eq "root") {
        Say "Note: $name works as root. Better: open it once and create a user, then run this again."
    }
    # Root in WSL needs no password from Windows. No recommended packages: with the SFTP server Debian would add an
    # SSH server of its own, which takes port 22 of localhost away from the one of Windows.
    $packages = 'need=; command -v tmux >/dev/null || need="$need tmux"; command -v python3 >/dev/null || need="$need python3"; ' +
        'command -v curl >/dev/null || need="$need curl"; ' +
        'ls /usr/lib/openssh/sftp-server /usr/libexec/openssh/sftp-server /usr/lib/ssh/sftp-server >/dev/null 2>&1 || s=1; ' +
        '[ -n "$need$s" ] || exit 0; echo "Installing in Linux:$need ${s:+SFTP server}"; ' +
        'if command -v apt-get >/dev/null; then export DEBIAN_FRONTEND=noninteractive; apt-get update -qq; apt-get install -y -qq --no-install-recommends $need ${s:+openssh-sftp-server}; ' +
        'elif command -v dnf >/dev/null; then dnf install -y -q $need ${s:+openssh-server}; ' +
        'elif command -v zypper >/dev/null; then zypper -nq install $need ${s:+openssh}; ' +
        'elif command -v pacman >/dev/null; then pacman -Sy --noconfirm --needed $need ${s:+openssh}; ' +
        'elif command -v apk >/dev/null; then apk add -q $need ${s:+openssh-sftp-server}; else exit 9; fi >/dev/null'
    Run-Linux "root" $packages ""
    if ($LASTEXITCODE -ne 0) { Stop-Here "could not install tmux, python3, curl and the SFTP server in $name. Install them there and run this again." }

    Run-Linux "" 'f=$(mktemp) && curl -fsSL "$1/install.sh" -o "$f" && LEITSTAND_FROM_WINDOWS=1 LEITSTAND_RELEASE_URL="$1" sh "$f"; r=$?; rm -f "$f"; exit $r' $Release
    if ($LASTEXITCODE -ne 0) { Stop-Here "the helper could not be installed in $name." }

    $schtasks = Run-Linux "" 'wslpath -a "$1"' "$env:SystemRoot\System32\schtasks.exe"
    if ("$schtasks" -notmatch '^/[A-Za-z0-9._/-]+$') { $schtasks = "/mnt/c/Windows/System32/schtasks.exe" }

    # What the phone's key runs. sshd would do the same: the login shell, a command, or SFTP.
    $login = @(
        '#!/bin/sh'
        '# Written by install.ps1 of Leitstand: where an SSH login of the phone arrives in WSL.'
        'c=$SSH_ORIGINAL_COMMAND'
        'unset SSH_ORIGINAL_COMMAND WSLENV'
        '[ -n "$SHELL" ] || SHELL=$(getent passwd "$(id -un)" | cut -d: -f7)'
        '[ -x "$SHELL" ] || SHELL=/bin/sh'
        'export SHELL LANG="${LANG:-C.UTF-8}"'
        '# After "wsl --shutdown" nothing holds this Linux any more: start the task again (it runs only once).'
        'case "$c" in'
        ('"" | *tmux* | *leitstand-iterm*serve) {0} /run /tn Leitstand </dev/null >/dev/null 2>&1 & ;;' -f $schtasks)
        'esac'
        'case "$c" in'
        '"") export TERM="${TERM:-xterm-256color}"; exec "$SHELL" -l ;;'
        '# Windows writes the name with a blank behind it.'
        'sftp-server.exe* | internal-sftp* | [A-Za-z]:[\\/]*sftp-server.exe*)'
        '    for s in /usr/lib/openssh /usr/libexec/openssh /usr/lib/ssh; do'
        '        [ ! -x "$s/sftp-server" ] || exec "$s/sftp-server"'
        '    done'
        '    exit 127 ;;'
        '*) exec "$SHELL" -c "$c" ;;'
        'esac'
    ) -join "`n"
    Run-Linux "" ("mkdir -p .local/bin && cat > .local/bin/leitstand-login <<'LOGIN' && chmod 755 .local/bin/leitstand-login`n$login`nLOGIN") ""
    if ($LASTEXITCODE -ne 0) { Stop-Here "could not write to the home folder in $name." }
    $home_ = Run-Native { & $wsl -d $name --cd "~" -e pwd }
    if ("$home_" -notmatch '^/[A-Za-z0-9._/@+-]+$') { Stop-Here "the home folder '$home_' in $name cannot be used here." }

    # ---- the way in: only administrators may change what a login runs
    [IO.Directory]::CreateDirectory($folder) | Out-Null
    Run-Native { & icacls.exe $folder /inheritance:r /grant:r "*S-1-5-32-544:(OI)(CI)F" /grant:r "*S-1-5-18:(OI)(CI)F" /grant:r "*S-1-5-32-545:(OI)(CI)RX" | Out-Null }
    if ($LASTEXITCODE -ne 0) { Stop-Here "could not protect $folder" }
    [IO.File]::WriteAllText($entry, (@(
        '@echo off'
        'set WSL_UTF8=1'
        'set WSLENV=SSH_ORIGINAL_COMMAND:TERM'
        ('"{0}" -d {1} --cd ~ -e {2}/.local/bin/leitstand-login' -f $wsl, $name, $home_)
    ) -join "`r`n") + "`r`n")

    # ---- WSL ends a Linux 15 s after the last Windows program that uses it, with every agent in it. This holds it.
    $action = New-ScheduledTaskAction -Execute $wsl -Argument ('-d {0} --cd ~ -e sleep infinity' -f $name)
    # Without a password and without a window; also before anybody signs in.
    $principal = New-ScheduledTaskPrincipal -UserId $sid -LogonType S4U
    $settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries `
        -DontStopIfGoingOnBatteries -MultipleInstances IgnoreNew -StartWhenAvailable
    Stop-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue
    Register-ScheduledTask -TaskName $task -Action $action -Principal $principal -Settings $settings -Force `
        -Trigger (New-ScheduledTaskTrigger -AtStartup) -Description "Keeps the WSL Linux with your coding agents running (Leitstand)." | Out-Null
    Start-ScheduledTask -TaskName $task

    # ---- Windows' SSH server
    if (-not (Get-Service sshd -ErrorAction SilentlyContinue)) {
        Say "Installing the Windows SSH server (Windows downloads it; that can take 15 minutes) ..."
        Add-WindowsCapability -Online -Name "OpenSSH.Server~~~~0.0.1.0" | Out-Null
        Start-Service sshd        # writes its configuration
        # New here, so nobody relies on it yet: let keys in, not passwords.
        $config = Join-Path $env:ProgramData "ssh\sshd_config"
        [IO.File]::WriteAllText($config, "# Leitstand: only keys (delete this line to allow passwords)`nPasswordAuthentication no`n" + [IO.File]::ReadAllText($config))
        Restart-Service sshd
    }
    Set-Service sshd -StartupType Automatic
    Start-Service sshd
    if (-not (Get-NetFirewallRule -Name "OpenSSH-Server-In-TCP" -ErrorAction SilentlyContinue)) {
        New-NetFirewallRule -Name "OpenSSH-Server-In-TCP" -DisplayName "OpenSSH SSH Server (sshd)" -Direction Inbound `
            -Protocol TCP -LocalPort 22 -Action Allow -Profile Private, Domain | Out-Null
    }

    # ---- the phone's key
    $file = Get-KeyFile
    $lines = @(Read-Keys $file)
    if (-not $PublicKey -and [Environment]::UserInteractive) {
        Say ""
        Say "In the app: Settings > Manage keys, create a key if there is none, and copy its public line."
        $PublicKey = Read-Host "Paste the line here (it starts with ssh-; Enter alone to skip)"
    }
    $PublicKey = "$PublicKey".Trim()
    if ($PublicKey) {
        if ($PublicKey -notmatch '^((?:ssh|ecdsa|sk)-[a-zA-Z0-9@.\-]+) ([A-Za-z0-9+/]{40,}={0,2})(?: ([^\r\n]*))?$') {
            Stop-Here "this is not a public key line. It looks like: ssh-ed25519 AAAA... name"
        }
        $blob = $Matches[2]
        $note = ("$($Matches[3])" -replace '[^A-Za-z0-9@._ -]', '').Trim()
        # Only into Linux, and nothing else over SSH (no forwarding).
        # The part after ";" is for PowerShell as OpenSSH's default shell, which would turn every exit code into 1;
        # to cmd it is only an argument.
        $line = ('restrict,pty,command="{0}; exit $LASTEXITCODE" {1} {2} {3}' -f $entry, $Matches[1], $blob, $note).Trim()
        $lines = @($lines | Where-Object { -not $_.Contains($blob) }) + $line
        Write-Keys $file $lines
    }

    # ---- what to enter in the app
    $route = Get-NetRoute -DestinationPrefix "0.0.0.0/0" -ErrorAction SilentlyContinue | Sort-Object { $_.RouteMetric + $_.InterfaceMetric } | Select-Object -First 1
    $address = $env:COMPUTERNAME
    if ($route) {
        $ip = Get-NetIPAddress -InterfaceIndex $route.InterfaceIndex -AddressFamily IPv4 -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($ip) { $address = $ip.IPAddress }
        $net = Get-NetConnectionProfile -InterfaceIndex $route.InterfaceIndex -ErrorAction SilentlyContinue
        if ($net -and $net.NetworkCategory -eq "Public") {
            Say "Note: Windows treats this network as public and lets nobody in. At home, set it to private:"
            Say "      Settings > Network & internet > your connection > Private network."
        }
    }
    Say ""
    Say "Done. In the app, add this computer: address $address, user $env:USERNAME."
    if (-not ($lines | Where-Object { $_.Contains($entry) })) { Say "No phone may connect yet: run this again and paste the key line." }
    Say "Start your agents inside tmux in $name (or from the app): only those can be shown."
    Say "The computer must be awake: Settings > System > Power."
}
Install-Leitstand
