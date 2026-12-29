#!/bin/sh
# Build from a committed tree, independent of the working copy and its Gradle outputs.
set -eu
revision=$(git rev-parse "$1^{commit}")
version=$2
dest=$3
mkdir -p "$dest/source"
git -C "$(git rev-parse --show-toplevel)" archive "$revision" | tar -x -C "$dest/source"
echo "$revision $version" > "$dest/release"
cd "$dest/source"
./gradlew -I experiments/native-runtime/classpath.gradle "-PdemoOutput=$dest" \
    "-PrelangRuntimeVersion=$version" :relang-native:demoClasspath
cp=$(cat "$dest/cp")
# Earlier qualification revisions provided one classpath for both the host and the library.
step_cp=$cp
if [ -f "$dest/step-cp" ]; then
    step_cp=$(cat "$dest/step-cp")
fi
"$JAVA_HOME/bin/native-image" --shared -Ob --parallelism=6 -J--enable-native-access=ALL-UNNAMED \
    -Drelang.runtime.version="$version" \
    --initialize-at-build-time=com.relang,org.antlr.v4.runtime,com.google.gson,com.google.protobuf \
    -cp "$step_cp" -o "$dest/librelang"
cd experiments/native-runtime
"$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$dest/classes" src/Compile.java \
    Runner.java WorkflowRunner.java WorkflowStore.java RuntimeVersion.java
