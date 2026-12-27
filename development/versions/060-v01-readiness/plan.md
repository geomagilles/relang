# 060 — Verify v0.1 end to end

- [ ] Require passing verification for all prerequisites and inspect subsequent changes. Reconcile the approved resolutions of 056–058 with the candidate specification, coverage register and exclusions.
- [ ] Extend [CompiledProgramTest](../../../relang-compiler/src/test/java/com/relang/compiler/CompiledProgramTest.java) and the shared corpus with the [acceptance scenarios](README.md#acceptance). Replay the design decision scenarios with fixed inputs and fresh processes.
- [ ] Build distributions from clean inputs. Test the native ABI from outside the build, deterministic runner traces, installed editors, CLI and compiler against one candidate. Save artifacts, versions, input hashes and failure traces.
- [ ] Rehearse the source migration and restore a prior execution with its archived build. Draft migration and release notes from the verified behavior. List platform limits and any open issues.
- [ ] Run `./gradlew :relang-compiler:test :relang-compiler:nativeCompilerTest` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
