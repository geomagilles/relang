#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to GraalVM Community 25.6.5.1}"

# Keep the measured interpreter and module format independent of the installed backend.
revision=6e3b379a62157da1017c78f519e1d89111ddd0d5
out="$PWD/build"
mkdir -p "$out/core" "$out/classes" "$out/generated" "$out/runtime" "$out/bulk/runtime"
git -C ../.. archive "$revision" build.gradle gradle gradlew relang-core specs/v0.1 > "$out/core.tar"
tar -xf "$out/core.tar" -C "$out/core"
printf "rootProject.name = 'ReLang'\ninclude 'relang-core'\n" > "$out/core/settings.gradle"
"$out/core/gradlew" -p "$out/core" -I "$PWD/classpath.gradle" "-PdemoOutput=$out" :relang-core:demoClasspath

# Only the compiler and root operations come from the earlier test interpreter.
compiler="$out/core/relang-core/src/test/java/com/relang/bytecode"
sed 's/enableYield = true/enableSerialization = true, enableYield = true/' \
    "$compiler/DurableRoot.java" > "$out/generated/DurableRoot.java"
"$JAVA_HOME/bin/javac" -cp "$(cat "$out/cp")" -processorpath "$(cat "$out/ap")" \
    -d "$out/classes" -s "$out/generated" "$compiler/BytecodeCompiler.java" \
    "$out/generated/DurableRoot.java" src/*.java
cp="$out/classes:$(cat "$out/cp")"
for program in examples/*.re; do
    name=$(basename "$program" .re)
    "$JAVA_HOME/bin/java" -cp "$cp" com.relang.bytecode.Compile "$program" "$out/runtime/$name.rbc"
done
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
