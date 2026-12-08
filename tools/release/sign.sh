#!/bin/bash
# sign.sh <in.apk> <out.apk>
# Signs a release APK with Trace's release key and the rotation record (lineage) that links it to the old key
# (the debug-style key used for 0.3.0–0.5.0). Phones with the old Trace accept it as a normal update; data stays.
# Keys live outside the repo: $TRACE_KEYS (default ~/.android) holds debug.keystore, trace-release.p12,
# trace-release.pass and trace-lineage.bin. Never commit them.
set -euo pipefail
IN=$1; OUT=$2; K=${TRACE_KEYS:-$HOME/.android}
B=${BUILD_TOOLS:-$(ls -d ${ANDROID_HOME:-/opt/android-sdk}/build-tools/* | sort -V | tail -1)}
for f in debug.keystore trace-release.p12 trace-release.pass trace-lineage.bin; do
  [ -f "$K/$f" ] || { echo "missing $K/$f" >&2; exit 1; }
done
"$B/apksigner" sign --in "$IN" --out "$OUT" --lineage "$K/trace-lineage.bin" --rotation-min-sdk-version 28 \
  --ks "$K/debug.keystore" --ks-pass pass:android --ks-key-alias androiddebugkey \
  --next-signer --ks "$K/trace-release.p12" --ks-pass "file:$K/trace-release.pass" --ks-key-alias trace
"$B/apksigner" verify --print-certs -v "$OUT" | grep -E "Verified using|Signer #|SHA-256" | head -12
