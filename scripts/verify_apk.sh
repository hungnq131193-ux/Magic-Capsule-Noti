#!/usr/bin/env bash
# Mandatory checks before sending or releasing an APK. Any failure => exit != 0.
set -uo pipefail
set +x
RAW_OUT="${1:?usage: verify_apk.sh <apk>}"
OUT="$(realpath "$RAW_OUT")"
REPO_DIR="$(cd "$(dirname "$0")/.." && pwd)"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
BT="$SDK_ROOT/build-tools/37.0.0"
cd "$REPO_DIR"
VC=$(git rev-list --count HEAD)
mkdir -p "$HOME/.horigin/out"
LOG="$HOME/.horigin/out/build-${VC}.log"
MAN=$(mktemp)
STR=$(mktemp)
trap 'rm -f "$MAN" "$STR"' EXIT
fail=0
check() { if "${@:2}"; then echo "PASS  $1"; else echo "FAIL  $1"; fail=1; fi; }
{
  echo "== verify $(basename "$OUT") @ $(date -u +%FT%TZ)"
  SIG=$("$BT/apksigner" verify --verbose --print-certs "$OUT" 2>&1); echo "$SIG" | grep -E "^Verifies|scheme v[23]|certificate (DN|SHA-256)"
  check "apksigner: Verifies"      grep -q "^Verifies" <<<"$SIG"
  check "apksigner: v2 or v3 = true" grep -qE "APK Signature Scheme v[23]\): true" <<<"$SIG"
  "$BT/aapt2" dump badging "$OUT" | grep -E "^package:|[sS]dkVersion|^application-label:"
  "$BT/aapt2" dump xmltree "$OUT" --file AndroidManifest.xml > "$MAN"
  "$BT/aapt2" dump strings "$OUT" > "$STR"
  check "R1 manifest: no accessibility"   bash -c "! grep -qi 'BIND_ACCESSIBILITY_SERVICE\|AccessibilityService\|accessibilityservice' '$MAN'"
  check "R1 source: no accessibility API" bash -c "! grep -rn 'AccessibilityService\|TYPE_ACCESSIBILITY_OVERLAY\|ACTION_ACCESSIBILITY_SETTINGS' app/src/"
  check "R3 manifest: no mic/usage/fgs" bash -c "! grep -qi 'RECORD_AUDIO\|PACKAGE_USAGE_STATS\|FOREGROUND_SERVICE' '$MAN'"
  # Allowed again by the user on 2026-12-22, for the drop card only.
  check "R3 source: overlay windows only in overlay/" bash -c "! (grep -rl 'TYPE_APPLICATION_OVERLAY' app/src/main/java | grep -v '/com/horigin/app/overlay/')"
  check "R3 source: network only in OtaUpdater + WeatherSource" bash -c "! (grep -rlE 'java\.net\.|HttpURLConnection|okhttp|Socket|WebView' app/src/main/java | grep -vE '^app/src/main/java/com/horigin/app/(core/OtaUpdater|sources/WeatherSource)\.kt$')"
  check "Clean branding: no external app name in repo" bash -c "! grep -ri 'isle' app/src/ DECISIONS.md KNOWN_ISSUES.md"
  check "Clean branding: no external app name in APK"  bash -c "! grep -riw 'isle' '$STR' '$MAN'"
  sha256sum "$OUT"
  ls -lh "$OUT"
  check "size < 50 MB" test "$(stat -c %s "$OUT")" -lt 52428800
  [ $fail -eq 0 ] && echo "RESULT: ALL PASS" || echo "RESULT: FAILED"
} 2>&1 | tee "$LOG"
grep -q "RESULT: ALL PASS" "$LOG"
