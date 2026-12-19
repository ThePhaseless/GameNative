#!/usr/bin/env bash
# Builds LatencyProbe.exe (the Windows probe behind "Test latency") for x86-64
# and installs it into app/src/main/assets, which is what the app packages.
# The exe is committed because CI has no MinGW; rerun this after editing the source.
#
# Prerequisites:
#   - MinGW-w64 for x86-64 (Debian/Ubuntu package gcc-mingw-w64-x86-64), which
#     provides x86_64-w64-mingw32-gcc and x86_64-w64-mingw32-objdump.
set -euo pipefail

APP="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
src_dir="$APP/app/src/main/windows/latency_probe"
out="$APP/app/src/main/assets/LatencyProbe.exe"

# Compile from the source directory so the artifact records a plain file name.
cd "$src_dir"
x86_64-w64-mingw32-gcc -O2 -Wall -municode -mwindows -s -Wl,--no-insert-timestamp \
    -o "$out" latency_probe.c -ldxguid

# d3d11 and xinput must be loaded at run time, or the exe fails to start without them.
imports="$(x86_64-w64-mingw32-objdump -p "$out" | grep 'DLL Name')"
if grep -qiE 'xinput|d3d11' <<<"$imports"; then
    echo "error: $out imports d3d11 or xinput statically" >&2
    exit 1
fi
if ! x86_64-w64-mingw32-objdump -f "$out" | grep -q 'pei-x86-64'; then
    echo "error: $out is not a pei-x86-64 image" >&2
    exit 1
fi

echo "built: $out"
