#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to GraalVM Community 25.6.5.1}"
runner="$PWD/build/runner"
cp="$runner:$PWD/build/benchmark-classes:$(cat build/cp)"
classes="$PWD/build/checks"
"$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$classes" ../../conformance/src/com/relang/conformance/EventScenario.java tests/*.java
"$JAVA_HOME/bin/java" -cp "$classes:$cp" com.relang.bytecode.CheckGraph
modules="$PWD/build/runtime"
case "${1:-benchmark}" in
    events)
        first="$PWD/../../relang-native/build/native/stepLibrary"
        incompatible="$PWD/../../relang-native/build/native/incompatibleStepLibrary"
        case "$(uname -s)" in
            Darwin) library=librelang.dylib ;;
            *) library=librelang.so ;;
        esac
        "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckReference "$first" "$incompatible/$library"
        journal=$(mktemp -d "$PWD/build/journal.XXXXXX")
        for probe in lock reentrant retry early sent uncertain; do
            "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckJournal "$probe" "$journal/$probe" "$first"
        done
        for phase in before after restored; do
            "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckJournal "$phase" "$journal" "$first"
        done
        for phase in setup replies before after recover restored; do
            status=0
            "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" \
                CheckManifest "$phase" "$journal/manifest" "$first" || status=$?
            case "$phase" in
                before|after) test "$status" = 86 ;;
                *) test "$status" = 0 ;;
            esac
        done
        second="$PWD/build/next"
        other=$(cat build/next/runtime-version)
        future="$PWD/build/future"
        (cd "$first" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckEvents "$modules")
        ;;
    benchmark)
        first="$modules"
        second="$PWD/build/bulk/runtime"
        other=$(cat build/runtime-version)
        future=""
        for lib in "$first" "$second"; do
            for test in CheckEvents CheckBody; do
                (cd "$lib" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" "$test" "$modules")
            done
        done
        (cd "$modules" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$runner" Runner)
        ;;
    *) echo "Usage: ./check.sh [events|benchmark]" >&2; exit 1 ;;
esac

store=$(mktemp -d "$PWD/build/workflows.XXXXXX")
phase() {
    "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckVersions "$@"
}
phase start "$store" "$modules" "$first" "$second" "$(cat build/runtime-version)" "$other" "$future"
phase unavailable "$store"
phase restart "$store" "$modules" "$second" "$future"
phase restore "$store"
