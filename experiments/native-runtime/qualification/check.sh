#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
base=$PWD/build/releases
cp="$base/patch/classes:$(cat "$base/patch/cp")"
tests=$base/recovery-tests
javac -proc:none -implicit:none -sourcepath "" -cp "$cp" -d "$tests" qualification/Recovery.java \
    Runner.java RuntimeVersion.java WorkflowRunner.java WorkflowStore.java
work=$(mktemp -d "$base/check.XXXXXX")
phase() {
    release=$base/$1
    # Exercise the current runner against the archived patch. Keep historical hosts for old starts.
    host=$release/classes
    if [ "$1" = patch ]; then host=$tests; fi
    java --enable-native-access=ALL-UNNAMED -cp "$host:$tests:$(cat "$release/cp")" Recovery "$2" "$work/$3" "$base" "$4"
}
phase old start control old
phase old start upgrade old
phase old control control old
phase patch upgrade upgrade old
for event in 0 1 2 3 4 5 6; do
    cmp "$work/control/$event.pb" "$work/upgrade/$event.pb"
done
echo "Control and upgrade agree through six completions."
phase legacy start legacy legacy
# Save the isolated catalog before admitting an incompatible patch.
catalog=$work/legacy/runtimes/abi-1-0.1.latest
cp "$catalog" "$work/original"
phase patch reject legacy legacy
cp "$work/original" "$catalog"
phase legacy control legacy legacy
echo "Format 2 rejected without mutation and recovered on the original release."
