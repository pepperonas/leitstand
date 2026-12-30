# A Windows computer as a user has it: WSL with Ubuntu and a user of their own. Plus a phone's key and a release.
$ErrorActionPreference = "Stop"
$env:WSL_UTF8 = "1"
wsl --install -d Ubuntu-24.04 --no-launch --web-download | Out-Null
wsl -d Ubuntu-24.04 -u root -e /usr/sbin/useradd -m -s /bin/bash dev
wsl --manage Ubuntu-24.04 --set-default-user dev | Out-Null
ssh-keygen -q -t ed25519 -N '' -C phone -f "$env:USERPROFILE\phone"
python -m pip wheel -q ./mac --no-deps -w rel
Copy-Item mac/install.sh, mac/install.ps1 rel
$wheel = Get-ChildItem rel/*.whl
[IO.File]::WriteAllText("$PWD/rel/SHA256SUMS.txt", (Get-FileHash $wheel).Hash.ToLower() + "  " + $wheel.Name + "`n")
Copy-Item "$env:USERPROFILE\phone", test-infra/linux/e2e.py rel
wsl -d Ubuntu-24.04 --cd "$PWD" -u root -e sh -c "cp -r rel /rel; chmod -R a+rX /rel; tr -d '\r' < rel/install.sh > /rel/install.sh; install -D -o dev -m 600 rel/phone /home/dev/.ssh/phone; chown -R dev /home/dev/.ssh"
