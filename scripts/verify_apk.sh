#!/usr/bin/env bash
# Section 10.3: mandatory checks before sending an APK. Any failure => exit != 0, do NOT send.
set -uo pipefail
set +x
OUT="${1:?usage: verify_apk.sh <apk>}"
BT="${ANDROID_HOME:-$HOME/android-sdk}/build-tools/37.0.0"
cd ~/horigin
VC=$(git rev-list --count HEAD)
LOG=~/.horigin/out/build-${VC}.log
MAN=$(mktemp); trap 'rm -f "$MAN"' EXIT
fail=0
check() { if "${@:2}"; then echo "PASS  $1"; else echo "FAIL  $1"; fail=1; fi; }
{
  echo "== verify $(basename "$OUT") @ $(date -u +%FT%TZ)"
  SIG=$("$BT/apksigner" verify --verbose --print-certs "$OUT" 2>&1); echo "$SIG" | grep -E "^Verifies|scheme v[23]|certificate (DN|SHA-256)"
  check "apksigner: Verifies"      grep -q "^Verifies" <<<"$SIG"
  # minSdk 30: the signer omits v2 when v3 is present (every API 28+ device verifies v3), so require v2 OR v3.
  check "apksigner: v2 or v3 = true" grep -qE "APK Signature Scheme v[23]\): true" <<<"$SIG"
  "$BT/aapt2" dump badging "$OUT" | grep -E "^package:|[sS]dkVersion|^application-label:"
  "$BT/aapt2" dump xmltree "$OUT" --file AndroidManifest.xml > "$MAN"
  check "R1 manifest: no accessibility"   bash -c "! grep -qi 'BIND_ACCESSIBILITY_SERVICE\|AccessibilityService\|accessibilityservice' '$MAN'"
  # R3 was relaxed by the owner on 2026-11-12 for the weather island only: INTERNET is allowed, but
  # network code may exist in WeatherSource.kt and nowhere else.
  check "R3 (relaxed) network code only in WeatherSource" bash -c "! grep -rlE 'java\.net\.|HttpURLConnection|okhttp|Socket|WebView' app/src/main/java | grep -v 'sources/WeatherSource.kt'"
  check "R1 source: no accessibility API" bash -c "! grep -rn 'AccessibilityService\|TYPE_ACCESSIBILITY_OVERLAY\|ACTION_ACCESSIBILITY_SETTINGS' app/src/"
  sha256sum "$OUT"
  ls -lh "$OUT"
  check "size < 50 MB" test "$(stat -c %s "$OUT")" -lt 52428800
  [ $fail -eq 0 ] && echo "RESULT: ALL PASS" || echo "RESULT: FAILED"
} 2>&1 | tee "$LOG"
grep -q "RESULT: ALL PASS" "$LOG"
