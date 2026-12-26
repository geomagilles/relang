#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to GraalVM Community 25.6.5.1}"
cp="$PWD/build/benchmark-classes:$(cat build/cp)"
classes="$PWD/build/tests"
"$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$classes" Runner.java tests/*.java
"$JAVA_HOME/bin/java" -cp "$classes:$cp" com.relang.bytecode.CheckGraph
modules="$PWD/build/runtime"
case "${1:-benchmark}" in
    events)
        cd ../../relang-native/build/native/stepLibrary
        exec "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckEvents "$modules"
        ;;
    benchmark) ;;
    *) echo "Usage: ./check.sh [events|benchmark]" >&2; exit 1 ;;
esac
for lib in build/runtime build/bulk/runtime; do
    for test in CheckEvents CheckBody; do
        (cd "$lib" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" "$test" "$modules")
    done
done
(cd "$modules" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes" Runner)
