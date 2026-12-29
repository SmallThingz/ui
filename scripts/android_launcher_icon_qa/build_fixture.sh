#!/bin/sh
# Build the tiny disposable independent fixture only. No Gradle, signer, or device.
set -eu
src=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
sdk=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}
: "${sdk:?Set ANDROID_SDK_ROOT or ANDROID_HOME}"
: "${JAVA_HOME:?Set JAVA_HOME to the existing JDK}"
out=${1:?Provide an existing dedicated QA artifact directory}
test -d "$out"; out=$(CDPATH= cd -- "$out" && pwd)
test ! -e "$out/fixture-unsigned.apk"
tools="$sdk/build-tools/37.0.0"; jar="$sdk/platforms/android-37.0/android.jar"
test -f "$jar"; test -x "$tools/aapt2";test -x "$tools/d8";test -x "$tools/zipalign"
stage=$(mktemp -d "$out/.launcher-icon-stage.XXXXXX")
trap 'rm -rf -- "$stage"' EXIT HUP INT TERM
export PATH="$JAVA_HOME/bin:$PATH"
mkdir "$stage/classes" "$stage/dex"
"$JAVA_HOME/bin/javac" -J-Xmx128m --release 8 -classpath "$jar" -d "$stage/classes" \
    "$src/LauncherIconProbe.java" "$src/IconProbeInstrumentation.java"
JAVA_TOOL_OPTIONS='-Xmx256m' "$tools/d8" --min-api 31 --lib "$jar" --output "$stage/dex" \
    "$stage/classes/smallthingz/qa/icons/LauncherIconProbe.class" \
    "$stage/classes/smallthingz/qa/icons/IconProbeInstrumentation.class"
"$tools/aapt2" link -I "$jar" --manifest "$src/AndroidManifest.xml" -o "$stage/unaligned.apk"
python3 - "$stage" <<'INNER'
import pathlib,sys,zipfile
p=pathlib.Path(sys.argv[1])
info=zipfile.ZipInfo("classes.dex",(1980,1,1,0,0,0))
info.compress_type=zipfile.ZIP_STORED
with zipfile.ZipFile(p/"unaligned.apk","a") as z:z.writestr(info,(p/"dex/classes.dex").read_bytes())
INNER
"$tools/zipalign" -f -P 16 4 "$stage/unaligned.apk" "$out/fixture-unsigned.apk"
"$tools/zipalign" -c -P 16 4 "$out/fixture-unsigned.apk"
sha256sum "$out/fixture-unsigned.apk"
