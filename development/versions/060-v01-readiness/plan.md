# 060 — Verify v0.1 end to end

- [ ] Require passing verification for all prerequisites and inspect subsequent changes. Reconcile the approved resolutions of 056–058 with the candidate specification, coverage register and exclusions.
- [ ] Extend [CompiledProgramTest](../../../relang-compiler/src/test/java/com/relang/compiler/CompiledProgramTest.java) and the shared corpus with the [acceptance scenarios](README.md#acceptance). Replay the design decision scenarios with fixed inputs and fresh processes.
- [ ] Build distributions from clean inputs. Test the native ABI from outside the build, deterministic runner traces, installed editors, CLI and compiler against one candidate. Save artifacts, versions, input hashes and failure traces.
- [ ] Rehearse the source migration and restore a prior execution with its archived build. Draft migration and release notes from the verified behavior. List platform limits and any open issues.
- [ ] Record which build and spec tree each suite used. Require proof the external consumer, native interpreter and standalone binary ran their own steps. Check fresh VSIX installation separately from the unpacked extension host, and IntelliJ plugin behavior separately from packaged bytes. Check real Writerside inspections and example discovery counts.
- [ ] Require an actual fixture and report per assigned scenario in the audit coverage table. Compare attempts, provider effects and consumed resolutions across both worker codecs and applicable native hosts. Record exclusions, owners, recovery differences and reviewed dispositions in development without updating governance files.
- [ ] Execute the failure model’s aggregate inspection loop over `failed.causes` and compare source order, metadata and local observations with optional telemetry removed.
- [ ] Run warmed JVM workloads, debugger stepping and mixed-process restore checks from Governance 09. Record throughput, restoration latency and size separately from native execution. Identify any pending deployment hardware qualification. The aggregate verification task alone does not run the benchmark.
- [ ] Run `./gradlew :relang-compiler:test :relang-compiler:nativeCompilerTest` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
