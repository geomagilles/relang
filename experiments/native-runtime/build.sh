#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to GraalVM Community 25.6.5.1}"

# Use the same compiler, interpreter and Protobuf classes as the JVM step API.
out="$PWD/build"
mkdir -p "$out/benchmark-classes" "$out/runtime" "$out/bulk/runtime"
case "${1:-benchmark}" in
    events)
        export GRAALVM_HOME="${GRAALVM_HOME:-$JAVA_HOME}"
        if [ "${RELANG_PREPARED:-}" != 1 ]; then
            exec ../../gradlew -p ../.. :relang-native:runnerBuild
        fi
        "$JAVA_HOME/bin/javac" -proc:none -cp "$(cat "$out/cp")" -d "$out/benchmark-classes" src/Compile.java
        ;;
    benchmark)
        ../../gradlew -p ../.. -I "$PWD/classpath.gradle" "-PdemoOutput=$out" :relang-native:demoClasspath
        "$JAVA_HOME/bin/javac" -proc:none -cp "$(cat "$out/step-cp")" -d "$out/benchmark-classes" src/*.java
        ;;
    *) echo "Usage: ./build.sh [events|benchmark]" >&2; exit 1 ;;
esac
cp="$out/benchmark-classes:$(cat "$out/cp")"
version=$(cat "$out/runtime-version")
"$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$out/runner" Runner.java RuntimeVersion.java WorkflowRunner.java WorkflowStore.java ReferenceRunner.java
for program in examples/*.re; do
    name=$(basename "$program" .re)
    "$JAVA_HOME/bin/java" -cp "$cp" com.relang.bytecode.Compile "$program" "$out/runtime/$name.rbc"
done
if [ "${1:-benchmark}" = events ]; then
    # Keep the bytecode format identical so routing is observable independently of module IDs.
    build_test_runtime() {
        mkdir -p "$out/$1"
        printf '%s' "$2" > "$out/$1/runtime-version"
        "$JAVA_HOME/bin/native-image" --shared -Ob --parallelism=6 -J--enable-native-access=ALL-UNNAMED \
            -Drelang.runtime.version="$2" \
            --initialize-at-build-time=com.relang,org.antlr.v4.runtime,com.google.gson,com.google.protobuf \
            -cp "$(cat "$out/step-cp")" -o "$out/$1/librelang"
    }
    line=${version%.*}
    build_test_runtime next "$line.$((${version##*.} + 1))"
    build_test_runtime future "${line%.*}.$((${line##*.} + 1)).0"
    exit 0
fi
cp "$out/runtime/"*.rbc "$out/bulk/runtime/"

# RuntimeLibrary reads the variant flags when Native Image initializes it at build time.
build_library() {
    "$JAVA_HOME/bin/native-image" --shared -Ob --parallelism=6 -R:MaxHeapSize=1g \
        -J--enable-native-access=ALL-UNNAMED -Drelang.benchmark.variant="$1" -Drelang.runtime.version="$version" \
        --initialize-at-build-time=com.relang,org.antlr.v4.runtime,com.google.gson,com.google.protobuf \
        -cp "$out/benchmark-classes:$(cat "$out/step-cp")" -o "$out/$2"
}
build_library reference runtime/librelang
build_library bulk bulk/runtime/librelang
build_library profile libprofile
