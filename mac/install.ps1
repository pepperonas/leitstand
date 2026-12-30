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
        Get-Process limited -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$folder\*" } | Stop-Process -Force
        Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue
        if ($linux) {
            Run-Linux "" 'curl -fsSL "$1/install.sh" | sh -s -- --uninstall; rm -f ~/.local/bin/leitstand-login' $Release
        }
        Remove-Item -Force $entry -ErrorAction SilentlyContinue
        if ((Test-Path $folder) -and -not (Get-ChildItem $folder -Filter *.cmd)) {
            for ($i = 0; $i -lt 10 -and (Get-ChildItem $folder -Filter "limited.*"); $i++) {
                Get-ChildItem $folder -Filter "limited.*" | Remove-Item -Force -ErrorAction SilentlyContinue
                Start-Sleep -Milliseconds 300
            }
            if (-not (Get-ChildItem -Force $folder)) { Remove-Item $folder }
        }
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
    # Everybody may create folders in ProgramData: one that somebody else made (and still owns) is not used.
    if (Test-Path $folder) {
        $there = Get-Item -Force $folder
        $owner = (Get-Acl $folder).GetOwner([Security.Principal.SecurityIdentifier]).Value
        if (($there.Attributes -band [IO.FileAttributes]::ReparsePoint) -or $owner -notin "S-1-5-32-544", "S-1-5-18") {
            Stop-Here "$folder was not made by this script. Look at what is in it, delete it and run this again."
        }
    } else { [IO.Directory]::CreateDirectory($folder) | Out-Null; $made = $true }
    $rights = New-Object Security.AccessControl.DirectorySecurity
    $rights.SetSecurityDescriptorSddlForm("O:BAG:BAD:P(A;OICI;FA;;;BA)(A;OICI;FA;;;SY)(A;OICI;0x1200a9;;;BU)")
    Set-Acl -Path $folder -AclObject $rights
    if ($made -and (Get-ChildItem -Force $folder)) { Stop-Here "somebody else wrote to $folder. Delete it and run this again." }

    # An administrator who comes in over SSH has full rights without being asked. The agents, and what they start
    # in Windows, must not get them: this small program passes them on without.
    $limited = Join-Path $folder "limited.exe"
    $source = @'
using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
static class Limited {
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct StartupInfo { public int cb; public string a, b, c; public int d, e, f, g, h, i, j, flags; public short k, l; public IntPtr m, stdin, stdout, stderr; }
    [StructLayout(LayoutKind.Sequential)] struct ProcessInfo { public IntPtr process, thread; public int pid, tid; }
    [StructLayout(LayoutKind.Sequential)] struct JobLimits { public long a, b; public uint flags; public UIntPtr c, d; public uint e; public UIntPtr f; public uint g, h; public ulong i, j, k, l, m, n; public UIntPtr o, p, q, r; }
    delegate bool Handler(uint type);
    static readonly Handler Ignore = delegate(uint type) { return type < 2; };
    [DllImport("advapi32", SetLastError = true)] static extern bool SaferCreateLevel(uint scope, uint level, uint open, out IntPtr handle, IntPtr reserved);
    [DllImport("advapi32", SetLastError = true)] static extern bool SaferComputeTokenFromLevel(IntPtr level, IntPtr token, out IntPtr result, uint flags, IntPtr reserved);
    [DllImport("advapi32", SetLastError = true, CharSet = CharSet.Unicode)] static extern bool CreateProcessAsUser(IntPtr token, string app, string line, IntPtr pa, IntPtr ta, bool inherit, uint flags, IntPtr env, string dir, ref StartupInfo si, out ProcessInfo pi);
    [DllImport("kernel32")] static extern IntPtr GetStdHandle(int which);
    [DllImport("kernel32", SetLastError = true)] static extern bool SetHandleInformation(IntPtr h, uint mask, uint flags);
    [DllImport("kernel32")] static extern uint WaitForSingleObject(IntPtr h, uint ms);
    [DllImport("kernel32")] static extern bool GetExitCodeProcess(IntPtr h, out uint code);
    [DllImport("kernel32")] static extern uint ResumeThread(IntPtr h);
    [DllImport("kernel32")] static extern bool TerminateProcess(IntPtr h, uint code);
    [DllImport("kernel32")] static extern bool SetConsoleCtrlHandler(Handler h, bool add);
    [DllImport("kernel32", SetLastError = true)] static extern IntPtr CreateJobObject(IntPtr a, IntPtr name);
    [DllImport("kernel32", SetLastError = true)] static extern bool SetInformationJobObject(IntPtr job, int what, ref JobLimits value, int size);
    [DllImport("kernel32", SetLastError = true)] static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
    static void Must(bool ok) { if (!ok) throw new Win32Exception(Marshal.GetLastWin32Error()); }
    static IntPtr Std(int which) { IntPtr h = GetStdHandle(which); if (h != IntPtr.Zero && h != (IntPtr)(-1)) SetHandleInformation(h, 1, 1); return h; }
    static string Run(string program, string args) {
        System.Diagnostics.ProcessStartInfo i = new System.Diagnostics.ProcessStartInfo(program, args);
        i.UseShellExecute = false; i.CreateNoWindow = true; i.RedirectStandardInput = i.RedirectStandardOutput = i.RedirectStandardError = true;
        using (System.Diagnostics.Process p = System.Diagnostics.Process.Start(i)) {
            p.StandardInput.Close(); p.ErrorDataReceived += delegate { }; p.BeginErrorReadLine();
            string text = p.StandardOutput.ReadToEnd(); p.WaitForExit(); return text;
        }
    }
    static bool Running(string wsl, string name) {
        foreach (string l in Run(wsl, "-l -q --running").Split('\n')) if (l.Trim() == name) return true;
        return false;
    }
    static int Main() {
        try {
            // The line as it was given, without the name of this program.
            string line = Environment.CommandLine;
            line = line.Substring((line[0] == '"' ? line.IndexOf('"', 1) : line.IndexOf(' ')) + 1).TrimStart();
            string name = line.Substring(0, line.IndexOf(' ')); line = line.Substring(name.Length + 1);
            string wsl = line.Substring(1, line.IndexOf('"', 1) - 1);
            // A Linux that this login starts would lack the Windows drives (/mnt/c): the task starts it.
            if (!Running(wsl, name)) {
                Run(Environment.SystemDirectory + "\\schtasks.exe", "/run /tn Leitstand");
                for (int i = 0; i < 60 && !Running(wsl, name); i++) System.Threading.Thread.Sleep(250);
            }
            IntPtr level, token;
            Must(SaferCreateLevel(2, 0x20000, 1, out level, IntPtr.Zero));                 // as a normal user. Not with "medium integrity" too: WSL then hangs
            Must(SaferComputeTokenFromLevel(level, IntPtr.Zero, out token, 0, IntPtr.Zero));
            StartupInfo si = new StartupInfo(); si.cb = Marshal.SizeOf(typeof(StartupInfo));
            si.flags = 0x100; si.stdin = Std(-10); si.stdout = Std(-11); si.stderr = Std(-12);
            ProcessInfo pi;
            SetConsoleCtrlHandler(Ignore, true);                                           // Ctrl+C belongs to the Linux side
            Must(CreateProcessAsUser(token, null, line, IntPtr.Zero, IntPtr.Zero, true, 4, IntPtr.Zero, null, ref si, out pi));
            // It ends together with this program (the connection is gone).
            JobLimits limits = new JobLimits(); limits.flags = 0x2000;
            IntPtr job = CreateJobObject(IntPtr.Zero, IntPtr.Zero);
            if (!SetInformationJobObject(job, 9, ref limits, Marshal.SizeOf(typeof(JobLimits))) || !AssignProcessToJobObject(job, pi.process)) {
                int e = Marshal.GetLastWin32Error(); TerminateProcess(pi.process, 1); throw new Win32Exception(e);
            }
            ResumeThread(pi.thread);
            WaitForSingleObject(pi.process, 0xFFFFFFFF);
            uint code; GetExitCodeProcess(pi.process, out code);
            return (int)code;
        } catch (Exception e) { Console.Error.WriteLine("Leitstand: " + e.Message); return 1; }
    }
}
'@
    $csc = Join-Path $env:SystemRoot "Microsoft.NET\Framework64\v4.0.30319\csc.exe"
    if (-not (Test-Path $csc)) { $csc = Join-Path $env:SystemRoot "Microsoft.NET\FrameworkArm64\v4.0.30319\csc.exe" }
    if (-not (Test-Path $csc)) { Stop-Here "the C# compiler of the .NET Framework 4 is missing." }
    $build = Join-Path $folder "limited.new"
    Remove-Item -Force "$build.cs", "$build.exe" -ErrorAction SilentlyContinue
    [IO.File]::WriteAllText("$build.cs", $source)
    $out = Run-Native { & $csc /nologo /optimize+ /warn:0 "/out:$build.exe" "$build.cs" }
    if ($LASTEXITCODE -ne 0) { Stop-Here "limited.exe could not be built: $out" }
    Remove-Item -Force "$build.cs"
    # In use while a phone is connected: a running program can be renamed, not overwritten.
    Get-ChildItem $folder -Filter "limited.old*" | Remove-Item -Force -ErrorAction SilentlyContinue
    if (Test-Path $limited) { Move-Item -Force $limited (Join-Path $folder "limited.old$([DateTime]::Now.Ticks)") }
    Move-Item "$build.exe" $limited

    Remove-Item -Force $entry -ErrorAction SilentlyContinue
    [IO.File]::WriteAllText($entry, (@(
        '@echo off'
        'set WSL_UTF8=1'
        'set WSLENV=SSH_ORIGINAL_COMMAND:TERM'
        ('"{0}" {2} "{1}" -d {2} --cd ~ -e {3}/.local/bin/leitstand-login' -f $limited, $wsl, $name, $home_)
    ) -join "`r`n") + "`r`n")

    # ---- WSL ends a Linux 15 s after the last Windows program that uses it, with every agent in it. This holds it.
    $action = New-ScheduledTaskAction -Execute $wsl -Argument ('-d {0} --cd ~ -e sleep infinity' -f $name)
    # Without a password and without a window; also before anybody signs in. Limited: from inside the Linux,
    # Windows programs can be started with the rights of any open WSL session, also this one.
    $principal = New-ScheduledTaskPrincipal -UserId $sid -LogonType S4U -RunLevel Limited
    $settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries `
        -DontStopIfGoingOnBatteries -MultipleInstances IgnoreNew -StartWhenAvailable
    Stop-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue
    Register-ScheduledTask -TaskName $task -Action $action -Principal $principal -Settings $settings -Force `
        -Trigger (New-ScheduledTaskTrigger -AtStartup) -Description "Keeps the WSL Linux with your coding agents running (Leitstand)." | Out-Null
    # The phone's login, a normal user, may start it.
    $service = New-Object -ComObject Schedule.Service
    $service.Connect()
    $service.GetFolder("\").GetTask($task).SetSecurityDescriptor("D:(A;;FA;;;BA)(A;;FA;;;SY)(A;;GRGX;;;$sid)", 0)
    Start-ScheduledTask -TaskName $task

    # ---- Windows' SSH server
    $service = Get-Service sshd -ErrorAction SilentlyContinue
    if (-not $service) {
        Say "Installing the Windows SSH server (Windows downloads it; that can take 15 minutes) ..."
        Add-WindowsCapability -Online -Name "OpenSSH.Server~~~~0.0.1.0" | Out-Null
    }
    if (-not $service -or ($service.Status -ne "Running" -and $service.StartType -ne "Automatic")) {
        # Nobody relies on it yet: let keys in, not passwords.
        Start-Service sshd        # writes its configuration
        $config = Join-Path $env:ProgramData "ssh\sshd_config"
        $text = [IO.File]::ReadAllText($config)
        if ($text -notmatch "(?m)^# Leitstand: only keys") {
            [IO.File]::WriteAllText($config, "# Leitstand: only keys (delete the next line to allow passwords)`nPasswordAuthentication no`n" + $text)
        }
        Restart-Service sshd
    } else {
        $sshd = Join-Path $env:SystemRoot "System32\OpenSSH\sshd.exe"
        $open = Run-Native { & $sshd -T -C "user=$env:USERNAME,host=localhost,addr=127.0.0.1" 2>$null } | Where-Object { $_ -match "^passwordauthentication yes" }
        if ($open) { Say "Note: the SSH server was in use here before and also accepts passwords. Safer: 'PasswordAuthentication no' in $env:ProgramData\ssh\sshd_config" }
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
