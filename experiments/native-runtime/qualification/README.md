# Historical native step runtime qualification

This experiment uses the runner/1 record and archived libraries without the
current validation exports. To reproduce it, use the complete
[experiment revision](https://github.com/geomagilles/relang/tree/30c1e4a321d9951ae5061a2be7617f8e2e50fa74/experiments/native-runtime),
including its Java host and scripts. All references to the current runner
below refer to that revision. For current recovery checks, run
`./gradlew :relang-native:runnerTest` at the repository root.

Run from `experiments/native-runtime` with the full Git history, JDK 21 available to Gradle,
GraalVM Community 25.6.5.1 with Native Image, Clang and Python 3. Use a fresh checkout
or move an earlier `build/releases` aside. These commands create local test catalogs only.

```sh
export PATH="$JAVA_HOME/bin:$PATH"  # JAVA_HOME points at GraalVM
./qualification/build.sh
./qualification/check.sh
./qualification/measure.sh
```

[Build](build.sh) exports committed trees with Git and builds each independently.
[Build flags](build-release.sh) use the revision's step classpath and override the version
for the experiment. No production release is implied. Preserve these commits when merging.
Compare the generated `build/releases/SHA256SUMS` with the [recorded digests](../results/unified/SHA256SUMS).
Native Image builds can differ in bytes. Use each run's own archived libraries for recovery.

| Directory | Source commit | Test label | Module reader | Purpose |
|---|---|---|---|---|
| old | 2bc822fc92ceb7679e51a62517eaa7b9255a0cd5 | 0.1.0 | 3 | Integrated compiler and control |
| patch | c744aecec65d371bff3a0d3a0b7915bdf454e0bc | 0.1.1 | 3 | Check request length before JVM decoding and reuse the empty native error buffer |
| future | 2bc822fc92ceb7679e51a62517eaa7b9255a0cd5 | 0.2.0 | 3 | Simulated unrelated default family |
| legacy | 239d3033ecd3f82e123e779c84a684644729a725 | 0.1.0 | 2 | Historical pre-loop-dispatch runtime |

## Recovery matrix

[Recovery.java](Recovery.java) and [check.sh](check.sh) passed on the [benchmark machine](../UNIFIED.md).
All libraries advertise ABI 1. Each originating compiler compiles [the program](recovery.re) once.
The format 3 control and upgrade use the same file. Each start persists its module,
state and two outstanding commands before `Runtime.halt`. No shutdown hook runs.
The upgrade uses the current Java runner with the archived patch library.
Fresh JVMs deliver the second reply first on all three iterations of a nested function call.
Both inputs and the host clock are fixed. The test treats published dispatches as effects.
It checks six distinct IDs, names, ordered integer arguments and final result 9.
It compares the entire serialized response at start and after each completion.

| Case | Observed outcome |
|---|---|
| 3 → original 0.1.0 and 3 → 0.1.1 with 0.2.0 default | Identical responses. The upgrade preserves the original runtime identity and module digest on every step. |
| Reinstall 0.1.0 after registering 0.1.1 | Catalog stays on 0.1.1. |
| Register another digest for 0.1.1 at the catalog boundary | Older workflows still select the first digest. A baseline already pinned to the other digest keeps it. |
| Missing selected library, missing module, invalid ABI or family in last-used identity | Resume failed, record bytes unchanged per fault. Restoring the artifacts and valid identity allowed the upgrade. |
| 3 → historical reader | Load rejected before any step. |
| 2 → integrated 0.1.1 in an isolated catalog | Explicit incompatible format error. Restoring the pre-install catalog let the historical runner finish the unchanged workflow. |

The historical library predates the required error query symbol. Use its own Java host
to start and recover it. The negative resume uses the current host and the incompatible
patch. Never mix these two example catalogs in service. Restoring the isolated catalog
is safe here because no record names the rejected build as its original or last runtime.

This covers a process crash, simulated completions and local files. It does not qualify
power loss, provider delivery, a real second ABI or language family, arbitrary newer
compiler output on older readers, other architectures, or cross-build worker snapshots.
Keep the [existing routing tests](../tests/CheckVersions.java) for equal-version builds,
redelivery and artifact corruption. See the [proposed contract](../../../specs/v0.1/contracts/10-runtime-compatibility.md).
