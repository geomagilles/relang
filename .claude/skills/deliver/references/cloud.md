# ReLang on Codex Cloud

## Environment

Start a new cloud task in the private **ReLang** environment with only
`geomagilles/relang` mounted at `/workspace/relang`. Choose the
requested target branch (`specs` for the v0.1 roadmap) and confirm its full commit
against GitHub. The branch and the protected `specs/` directory are different things.
Codex may name its local branch `work`. Compare `git rev-parse HEAD` with
`git ls-remote origin refs/heads/specs` for a new check on that target. For a
resumed delivery compare with the existing PR head and inspect its diff against
the fetched base. A branch label alone cannot identify the tested revision.
Start with a fresh checkout of the intended revision. Never update an existing
checkout across specification changes. Follow the [protection rules](../../../../AGENTS.md#specification-protection)
before running any setup or build commands.

The environment's **Start skill** contains startup instructions in Cloud settings.
They may be absent from the task's skill catalog. Use the commands here directly.
In each Bash shell, run `source /workspace/relang-env/activate` after the fingerprint
check. This sets the toolchains, proxy and trust store, Xvfb path, editor executable
and external caches. If activation is missing, check the environment's install log.
Repair or refresh the environment and start a fresh task before claiming readiness.
An unpublished draft or a successful setup chat alone is insufficient.

Match the [Linux CI workflow](../../../../.github/workflows/ci.yml) and
[build prerequisites](../../../../README.md#verification). Prepare these dependencies
outside the repository and persist their paths for new tasks.

- Use Linux x86-64, a JDK 21 toolchain at `TOOLCHAIN_21`, Node.js 24 with npm,
  Python 3.10+ with PyYAML, Git, unzip, a C/C++ toolchain and zlib development headers.
- Install the GraalVM Community archive pinned in CI using its SHA-256 check.
  Point `GRAALVM_HOME` and `JAVA_HOME` at that installation. Put its `bin` on `PATH`.
  Give the build user a writable GraalVM resource cache outside the checkout.
- Provide Xvfb, xauth, the desktop libraries needed by Electron and IntelliJ, and a
  working Docker daemon supporting Linux amd64 bind mounts for
  [Writerside](../../../../relang-docs/build.gradle). The Docker CLI alone is insufficient.
  Check free disk space before pulling the builder, especially with Docker's `vfs` driver.
  The ReLang installer imports the digest-pinned Linux amd64 filesystem as one
  layer on `vfs` and verifies the image's command, environment and working directory.
  If the image is missing, inspect and rerun `bash /workspace/relang-env/install.sh`
  after capturing the fingerprint. Check the image tag against the current build.
- When using a preinstalled VS Code distribution, set `VSCODE_EXECUTABLE_PATH` to
  the executable consumed by the [host test](../../../../relang-vscode/test/host.cjs).
  Read the version from the adjacent `resources/app/package.json`. Launching the
  Electron binary directly for `--version` can fail before the host test runs.
  Check the packaged extension actually activates and communicates with the LSP.
- Check access to repository dependencies, editor distributions and the Writerside
  image. A proxy denial during a download can prevent Gradle configuration before
  any tests run. Identify the blocked host and affected task. Use narrowly approved
  access and retry the original commands. Verify the running task can download
  the dependency even if the draft lists the host. Keep caches outside the checkout.
  Never put tokens in setup scripts or expand access to unrelated repositories.

The private environment uses the package manager preset with unrestricted internet
off. When troubleshooting a denial, check the exact redirect host against the
effective policy in the running task. These are the configured additional domains.

| Dependency | Hosts |
|---|---|
| IntelliJ | `cache-redirector.jetbrains.com`, `data.services.jetbrains.com`, `download-cdn.jetbrains.com`, `download.jetbrains.com`, `packages.jetbrains.team`, `plugins.jetbrains.com`, `www.jetbrains.com` |
| IntelliJ dependency redirects | `artifacts-caching-proxy.aws.intellij.net`, `d2cico3c979uwg.cloudfront.net`, `d2s4y8xcwt8bet.cloudfront.net` |
| VS Code | `update.code.visualstudio.com`, `vscode.download.prss.microsoft.com` |

This list documents the setup. It gives no authority to change permissions.

## Verification

For `$deliver check-cloud`, verify the named environment from the cloud task context.
Use a clean checkout and confirm the expected SHA independently. Inspect the build
tasks for writes first. Run the following from the repository root in a Bash
subshell. Reuse the commands on a delivery candidate only after recording its
local changes. The script prints the location of a fresh evidence directory
outside the checkout. It archives the fast suites before the full run repeats them.
The [verification tasks](../../../../gradle/verification.gradle) run `npm ci` in
`relang-vscode` and include the packaged VS Code host test in `verifyAll`.

```bash
set -euo pipefail
export GIT_OPTIONAL_LOCKS=0
guard=.claude/skills/spec-diff/scripts/spec_state.py
fingerprint=$(python3 -B "$guard")
trap 'python3 -B "$guard" --expect "$fingerprint" || exit 1' EXIT
if [[ ! -r /workspace/relang-env/activate ]]; then
    echo 'Missing ReLang activation script. Check the environment install log.' >&2
    exit 1
fi
source /workspace/relang-env/activate
evidence=$(mktemp -d /workspace/relang-verification.XXXXXXXX)
printf 'Verification evidence in %s\n' "$evidence"
git rev-parse HEAD
git status --short --branch
failed=0
run_check() {
    "$@" || { printf 'Failed: %s\n' "$*" >&2; failed=1; }
}
log_build() {
    local log=$1
    shift
    "$@" 2>&1 | tee "$evidence/$log"
}
run_check python3 -B .claude/skills/skill-audit/scripts/check.py
run_check python3 -B .claude/skills/roadmap-audit/scripts/check.py
for suite in roadmap-audit skill-audit spec-diff; do
    run_check python3 -B -m unittest discover -s ".claude/skills/$suite/scripts"
done
run_check node --version
run_check npm --version
run_check docker info --format '{{.ServerVersion}}'
if [[ -n ${TOOLCHAIN_21:-} ]]; then
    run_check "$TOOLCHAIN_21/bin/java" -version
    run_check log_build fast.log env -u GRAALVM_HOME JAVA_HOME="$TOOLCHAIN_21" PATH="$TOOLCHAIN_21/bin:$PATH" \
        ./gradlew --continue --no-build-cache --rerun-tasks verifyFast
    run_check tar -czf "$evidence/fast-xml.tar.gz" relang-{core,lsp,docs}/build/test-results/test/TEST-*.xml
else
    echo 'Missing TOOLCHAIN_21' >&2
    failed=1
fi
python3 -B "$guard" --expect "$fingerprint"
if [[ -n ${GRAALVM_HOME:-} && -n ${TOOLCHAIN_21:-} ]]; then
    run_check "$GRAALVM_HOME/bin/native-image" --version
    run_check log_build full.log env JAVA_HOME="$GRAALVM_HOME" PATH="$GRAALVM_HOME/bin:$PATH" \
        xvfb-run -a ./gradlew --continue --no-build-cache --rerun-tasks \
        "-Porg.gradle.java.installations.paths=$TOOLCHAIN_21" verifyAll
else
    echo 'Full verification requires GRAALVM_HOME and TOOLCHAIN_21' >&2
    failed=1
fi
git status --short --branch
exit "$failed"
```

Inspect `fast.log`, `full.log` and the [required suites](../../../../gradle/verification.gradle).
Count tests and skips separately using `fast-xml.tar.gz` for `verifyFast` and
`relang-*/build/test-results/*/TEST-*.xml` for `verifyAll`,
including the specification grammar and native continuation tests. Check JVM and
native conformance, compiled programs, the shared library and one-event runner,
LSP and tokenizer results, VSIX activation, the IntelliJ plugin ZIP and host test,
and `relang-docs/build/writerside/output/report.json` with the rendered site.
Record the evidence directory, failures and missing outputs. Exclude stale reports
from tasks that did not execute in the corresponding log. Check for unexpected changes.
Finish with `python3 -B .claude/skills/spec-diff/scripts/spec_history.py <base>`
and `git diff --exit-code <base>...HEAD -- specs/` against the verified target
reference or SHA. Report any mismatch without restoring files.

If a prerequisite fails, continue feasible independent checks and report each blocked
suite. Retry after correcting the environment. A green GitHub Actions job is separate
evidence. Only claim cloud readiness after a full successful run in a fresh task using
the saved environment. Never publish an incomplete increment to trigger CI.
