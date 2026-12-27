#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?Set JAVA_HOME to GraalVM Community 25.6.5.1}"
base=$PWD/build/releases
mkdir -p build
mkdir "$base" || { echo "Move the existing build/releases directory aside before rebuilding." >&2; exit 1; }
integrated=2bc822fc92ceb7679e51a62517eaa7b9255a0cd5
qualification/build-release.sh "$integrated" 0.1.0 "$base/old"
qualification/build-release.sh c744aecec65d371bff3a0d3a0b7915bdf454e0bc 0.1.1 "$base/patch"
qualification/build-release.sh "$integrated" 0.2.0 "$base/future"
qualification/build-release.sh 239d3033ecd3f82e123e779c84a684644729a725 0.1.0 "$base/legacy"
compile() {
    dir=$base/$1
    "$JAVA_HOME/bin/java" -cp "$dir/classes:$(cat "$dir/cp")" com.relang.bytecode.Compile \
        "qualification/$2.re" "$dir/$2.rbc"
}
for program in recovery loop retain consume; do compile old "$program"; done
compile legacy recovery
(cd "$base" && shasum -a 256 */librelang.*[bo] */*.rbc > SHA256SUMS)
