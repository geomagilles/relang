#!/bin/sh
set -eu
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to GraalVM Community 25.6.5.1}"
cp="$PWD/build/classes:$(cat build/cp)"
classes="$PWD/build/tests"
"$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$classes" Runner.java tests/*.java
"$JAVA_HOME/bin/java" -cp "$classes:$cp" com.relang.bytecode.CheckGraph
modules="$PWD/build/runtime"
for lib in build/runtime build/bulk/runtime; do
    (cd "$lib" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes:$cp" CheckBody "$modules")
done
(cd "$modules" && "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "$classes" Runner)
