#!/bin/sh
# Times the signal processing on a connected phone, without installing an app.
# Usage: tools/benchmark/device_dsp.sh [adb serial]
set -e
cd "$(dirname "$0")/../../android"
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
ADB="$SDK/platform-tools/adb ${1:+-s $1}"
D8=$(ls -d "$SDK"/build-tools/*/d8 | tail -1)
OUT=$(mktemp -d)
./gradlew -q :audiocore:benchClasses
STDLIB=$(find "$HOME/.gradle/caches/modules-2" -name 'kotlin-stdlib-2*.jar' ! -name '*sources*' | sort | tail -1)
"$D8" --release --min-api 26 --output "$OUT" "$STDLIB" \
  $(find ../build/audiocore/classes/kotlin/main ../build/audiocore/classes/kotlin/bench -name '*.class')
$ADB push "$OUT/classes.dex" /data/local/tmp/dsp.dex > /dev/null
# taskset picks the small cores, then the large ones, of a phone with six small and two large cores.
for mask in 3f c0; do
  echo "Cores $mask"
  $ADB shell "cd /data/local/tmp && ANDROID_DATA=/data/local/tmp taskset $mask dalvikvm64 -cp dsp.dex com.softwareanc.audiocore.bench.DeviceBenchmarkKt"
done
$ADB shell rm -rf /data/local/tmp/dsp.dex /data/local/tmp/dalvik-cache
rm -r "$OUT"
