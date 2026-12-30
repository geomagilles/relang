---
name: native
description: Implement or validate ReLang native embedding, the GraalVM interpreter and relangc standalone binaries against JVM behavior.
---

# Verify native execution paths

During delivery, follow the [merge candidate rules](../deliver/SKILL.md#verify-the-final-candidate).
For an explicit range, defer all native execution, including focused probes,
until the final PR clears review and all other required checks. Run the full
suite once on that combined candidate. An explicit on-demand request can
select a different time or a narrower scope.

Match the toolchain in
[`relang-native/README.md`](../../../relang-native/README.md), check `native-image --version`
and keep JDK 21 available for the Gradle toolchain. From the repository root, run
`./gradlew --continue verifyNative` for the whole native suite. Use the tasks below
for an explicitly narrower request. Release verification includes this suite via `verifyRelease`.

| Path | Required evidence |
| --- | --- |
| Native interpreter and recovery | Run `./gradlew :relang-native:nativeInterpreterTest conformanceNative :relang-runner:nativeBytecodeTest` for CLI and JVM/native checkpoint cases. |
| Standalone compiler | Run `./gradlew :relang-compiler:compiledProgramTest :relang-compiler:nativeCompilerTest` for both compiler launchers, actual standalone execution and rejection of invalid source. |
| Embedded library and reference runner | Run `./gradlew :relang-native:runnerTest`. This builds the shared library and exercises it in an external process, including one-event steps and restart. Its managedRunnerTest dependency compiles standalone C clients, compares queued traces and interrupts journal writes. Package only the production stepLibrary output. Follow `relang-native/README.md` for isolate and thread ownership. |

A native executable alone leaves embedding unverified. When asked to implement missing embedding support, expose a minimal interface over existing core operations. Define input encoding, buffer ownership, handle lifetime, error transport and versioning. Test validation, start, command retrieval, snapshot export and restore, single-event resume and cleanup where supported. Prevent Java exceptions from escaping the native boundary.

Use common `conformance` inputs. Compare typed results, diagnostics, exit codes where applicable and restored behavior. Capture artifact paths and commands. Report missing toolchains or targets separately from behavioral failures.
