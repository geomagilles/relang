#!/bin/sh
set -eu
lib=$1
root=$2
crash=$3
cd "$root"
src="$root/relang-native/src/test/c"
out=$(mktemp -d "$root/relang-native/build/managed.XXXXXX")
trap 'rm -rf "$out"' EXIT
cp=$(cat experiments/native-runtime/build/cp)
version=$(cat experiments/native-runtime/build/runtime-version)
"$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$out" \
    conformance/src/com/relang/conformance/EventScenario.java "$src/RunnerFixtures.java"
"$JAVA_HOME/bin/java" -cp "$out:$cp" RunnerFixtures conformance/events "$out/fixtures"

client() {
    "${CC:-cc}" -std=c11 -pthread -Wall -Wextra -Werror -I"$1" -L"$1" "-Wl,-rpath,$1" \
        "$src/$2.c" -lrelang -o "$out/$3"
}
client "$lib" runner runner
client "$lib" journal journal
client "$crash" journal interrupted
java="$JAVA_HOME/bin/java"
unset JAVA_HOME GRAALVM_HOME CLASSPATH
mkdir "$out/store"
(cd "$out/store" && "$out/runner" "$out/fixtures" "$version")
python3 -B "$src/recovery.py" "$out" "$root/conformance/events/queued"
"$java" -cp "$out:$cp" RunnerFixtures check-failure "$out"
