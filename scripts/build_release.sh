#!/usr/bin/env bash
set -euo pipefail
set +x                                   # never enable xtrace (would leak secrets)
source ~/.horigin/secrets.env
if { [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/javac" ]; } && [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/javac ]; then
  export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
  export PATH="$JAVA_HOME/bin:$PATH"
fi
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
cd ~/horigin
./gradlew --no-daemon clean lintRelease testReleaseUnitTest assembleRelease
APK=$(ls app/build/outputs/apk/release/*.apk | head -1)
VN=$(grep -m1 versionName app/build.gradle.kts | sed -E 's/.*"(.*)".*/\1/')
VC=$(git rev-list --count HEAD)
OUT=~/.horigin/out/Magic-Capsule-Noti-v${VN}-${VC}.apk
cp "$APK" "$OUT"
echo "$OUT"
