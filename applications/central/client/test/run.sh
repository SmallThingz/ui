#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
: "${KOTLIN_JARS:?absolute directory of Kotlin compiler and dependency jars}"
: "${ANDROID_JAR:?absolute path to Android API jar}"
out=$(mktemp -d)
trap 'rm -f "$out/Theme.kt" "$out/R.kt" "$out/check.jar"; rmdir "$out"' EXIT
# Use the real panel with a compile-only theme fixture and generated resource IDs.
panel=../src/main/kotlin/smallthingz/ui/central/CentralPanel.kt
cp test/Theme.fixture "$out/Theme.kt"
{
    echo 'package smallthingz.ui'
    echo 'object R { object string {'
    grep -o 'R.string.central_[a-z_]*' "$panel" | sort -u | sed 's/R.string.\(.*\)/const val \1 = 0/'
    echo '} }'
} > "$out/R.kt"
stdlib="$KOTLIN_JARS/kotlin-stdlib.jar"
java -Xmx768m -XX:ActiveProcessorCount=2 -cp "$KOTLIN_JARS/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -jvm-target 17 -no-stdlib -no-reflect -classpath "$stdlib:$ANDROID_JAR" \
  "$panel" "$out/Theme.kt" "$out/R.kt" kotlin/*.kt test/*.kt -d "$out/check.jar"
java -Xmx128m -cp "$out/check.jar:$stdlib" smallthingz.central.bridge.CheckKt
