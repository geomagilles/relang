#!/bin/sh
# Called from the repository root. Keep generated sources out of the checkout.
set -eu
root=$PWD
sdk=$root/relang-python
build=$sdk/build
mkdir -p "$build"
work=$(mktemp -d "${TMPDIR:-/tmp}/relang-python.XXXXXXXX")
trap '/bin/rm -rf "$work"' EXIT
unset PYTHONPATH PYTHONHOME RELANG_FIXTURES PYTHONOPTIMIZE
export PIP_DISABLE_PIP_VERSION_CHECK=1
case "$1" in
unit|wheel)
    python3 -m venv "$work/env"
    py=$work/env/bin/python
    "$py" -m pip install -q --only-binary=:all: -r "$sdk/requirements-build.txt"
    cp -R "$sdk/src/relang" "$work/"
    proto="$work/relang/_proto"
    mkdir "$proto"
    touch "$proto/__init__.py"
    # Compile under the package namespace so imports stay local to the SDK.
    schemas=$root/relang-core/src/main/proto
    cp "$schemas/resumable_state.proto" "$proto/"
    sed 's|"resumable_state.proto"|"relang/_proto/resumable_state.proto"|' "$schemas/step.proto" > "$proto/step.proto"
    cd "$work"
    "$py" -m grpc_tools.protoc -I. --python_out=. relang/_proto/*.proto
    if [ "$1" = unit ]; then
        PYTHONPATH="$sdk/tests" "$py" -B -m unittest -v test_core.ValuesTest test_core.ModuleTest \
            test_native.DiscoveryTests test_runner.RunnerTests
        exit
    fi
    case "$(uname -s)" in
        Darwin) lib=librelang.dylib ;;
        Linux) lib=librelang.so ;;
        *) echo "Unsupported platform" >&2; exit 1 ;;
    esac
    cp "$root/relang-native/build/native/stepLibrary/$lib" relang/
    cp "$sdk/setup.py" .
    cp=$RELANG_HOST_CP
    mkdir -p "$build/compiler"
    printf '%s\n' "$cp" > "$build/compiler/cp"
    "$JAVA_HOME/bin/javac" -proc:none -cp "$cp" -d "$build/compiler" \
        "$root/experiments/native-runtime/src/Compile.java" \
        "$root/conformance/src/com/relang/conformance/EventScenario.java" \
        "$root/relang-native/src/test/c/RunnerFixtures.java"
    "$JAVA_HOME/bin/java" -cp "$build/compiler:$cp" RunnerFixtures "$root/conformance/events" "$build/fixtures"
    cp "$root/conformance/events/queued/"*.* "$build/fixtures/"
    cp "$root/conformance/events/transitive-calls/worker.re" "$build/fixtures/transitive-calls.re"
    for fixture in handle-identity wait-await direct-join direct-race positional-await; do
        mkdir -p "$build/fixtures/$fixture"
        cp "$root/conformance/events/$fixture/"*.* "$build/fixtures/$fixture/"
    done
    cp "$build/fixtures/semantics" relang/semantics.txt
    "$py" -m pip wheel --no-build-isolation --no-deps -w dist .
    mkdir -p "$build/dist"
    set -- dist/*.whl
    test "$#" = 1
    cp "$1" "$build/$1"
    echo "$build/$1" > "$build/wheel-path"
    ;;
installed)
    python3 -m venv "$work/env"
    cp "$(cat "$build/wheel-path")" "$work/"
    cp -R "$sdk/tests" "$sdk/examples" "$build/fixtures" "$work/"
    cd "$work"
    unset JAVA_HOME GRAALVM_HOME CLASSPATH DYLD_LIBRARY_PATH LD_LIBRARY_PATH
    export PATH="$work/env/bin" RELANG_FIXTURES="$work/fixtures"
    python -m pip install -q --only-binary=:all: ./*.whl
    python -I -B - <<'PY'
import unittest
loader = unittest.defaultTestLoader
suite = loader.discover("tests")
from test_restart import RestartTests
required = {"test_core_resume_in_new_host_matches_each_native_response",
            "test_reopen_both_managed_orders",
            "test_interrupted_handler_reconciles_without_second_send"}
if not required.issubset(loader.getTestCaseNames(RestartTests)):
    raise SystemExit("Missing process recovery coverage")
result = unittest.TextTestRunner(verbosity=2).run(suite)
if not result.testsRun or not result.wasSuccessful() or result.skipped:
    raise SystemExit("Empty, failed or skipped installed SDK tests")
PY
    python -I examples/direct.py fixtures/queued.rbc
    python -I examples/managed.py
    ;;
*) exit 2 ;;
esac
