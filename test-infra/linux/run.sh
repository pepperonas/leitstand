#!/bin/sh
# Helper suite and end-to-end run on real Linux systems. Usage: run.sh [image …]   (default: all below)
set -eu
cd "$(dirname "$0")"
ALL="debian:12 debian:13 ubuntu:22.04 ubuntu:24.04 rockylinux:9 fedora:latest opensuse/tumbleweed alpine:latest"
REL=$(mktemp -d)
trap 'rm -rf "$REL"' EXIT
chmod 755 "$REL"
# A release as the workflow builds it.
${PYTHON:-python3} -m pip wheel -q ../../mac --no-deps -w "$REL"
cp ../../mac/install.sh "$REL/"
(cd "$REL" && { sha256sum ./*.whl 2>/dev/null || shasum -a 256 ./*.whl; } | sed 's# \./# #' > SHA256SUMS.txt && chmod 644 ./*)
one() {
    tag="leitstand-linux-$(echo "$1" | tr '/:' '--')"
    if docker build -q --build-arg BASE="$1" -t "$tag" . >/dev/null 2>"$REL/$tag.err" &&
        docker run --rm --init -v "$PWD/../../mac:/src:ro" -v "$PWD/../../agent/testdata:/tmp/agent/testdata:ro" -v "$REL:/rel:ro" "$tag" >"$REL/$tag.log" 2>&1; then
        echo "PASS $1"; [ -z "${VERBOSE:-}" ] || cat "$REL/$tag.log"
    else
        echo "FAIL $1"; cat "$REL/$tag.err" "$REL/$tag.log" 2>/dev/null | tail -60; touch "$REL/failed"
    fi
}
n=0
for image in ${*:-$ALL}; do
    one "$image" &
    n=$((n + 1))
    [ $((n % ${JOBS:-3})) -ne 0 ] || wait
done
wait
[ ! -e "$REL/failed" ]
