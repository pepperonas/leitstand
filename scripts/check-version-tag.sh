#!/usr/bin/env bash
# Fails unless a release tag is exactly `v` + versionName from app/build.gradle.kts and that
# versionName is strict SemVer 2.0.0 (pre-release allowed, build metadata not: tags carry none).
# Run by the release workflow before anything is built; pinned by ReleaseWorkflowTest.
#
#   scripts/check-version-tag.sh v0.4.0
#   scripts/check-version-tag.sh v0.4.0 path/to/build.gradle.kts
set -euo pipefail

tag="${1:-}"
file="${2:-app/build.gradle.kts}"

name=$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]*)".*$/\1/p' "$file" | head -n 1)
if [ -z "$name" ]; then
  echo "check-version-tag: no versionName in $file" >&2
  exit 1
fi

# The SemVer 2.0.0 grammar (semver.org, "suggested regular expression") without build metadata.
num='(0|[1-9][0-9]*)'
ident='(0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)'
semver="^${num}\\.${num}\\.${num}(-${ident}(\\.${ident})*)?\$"
if ! printf '%s' "$name" | grep -Eq "$semver"; then
  echo "check-version-tag: versionName '$name' is not SemVer 2.0.0 (without build metadata)" >&2
  exit 1
fi

if [ "$tag" != "v$name" ]; then
  echo "check-version-tag: tag '$tag' is not 'v$name' (versionName in $file)" >&2
  exit 1
fi
echo "Tag $tag matches versionName $name"
