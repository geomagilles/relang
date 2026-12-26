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
        ../../gradlew -p ../.. -I "$PWD/classpath.gradle" "-PdemoOutput=$out" \
            :relang-native:demoClasspath :relang-native:stepLibrary
        "$JAVA_HOME/bin/javac" -proc:none -cp "$(cat "$out/cp")" -d "$out/benchmark-classes" src/Compile.java
        ;;
    benchmark)
        ../../gradlew -p ../.. -I "$PWD/classpath.gradle" "-PdemoOutput=$out" :relang-native:demoClasspath
        "$JAVA_HOME/bin/javac" -proc:none -cp "$(cat "$out/cp")" -d "$out/benchmark-classes" src/*.java
        ;;
    *) echo "Usage: ./build.sh [events|benchmark]" >&2; exit 1 ;;
esac
cp="$out/benchmark-classes:$(cat "$out/cp")"
for program in examples/*.re; do
    name=$(basename "$program" .re)
    "$JAVA_HOME/bin/java" -cp "$cp" com.relang.bytecode.Compile "$program" "$out/runtime/$name.rbc"
done
if [ "${1:-benchmark}" = events ]; then exit 0; fi
cp "$out/runtime/"*.rbc "$out/bulk/runtime/"

# RuntimeLibrary reads the variant flags when Native Image initializes it at build time.
build_library() {
    "$JAVA_HOME/bin/native-image" --shared -Ob --parallelism=6 -R:MaxHeapSize=1g \
        -J--enable-native-access=ALL-UNNAMED -Drelang.benchmark.variant="$1" \
        --initialize-at-build-time=com.relang,org.antlr.v4.runtime,com.google.gson,com.google.protobuf \
        -cp "$cp" -o "$out/$2"
}
build_library reference runtime/librelang
build_library bulk bulk/runtime/librelang
build_library profile libprofile
