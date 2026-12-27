---
name: native
description: Implement or validate ReLang native embedding, the GraalVM interpreter and relangc standalone binaries against JVM behavior.
---

# Verify native execution paths

Match the toolchain version required by `relang-native/README.md` before building the library. From `experiments/native-runtime/`, follow its README to run `./build.sh events` before `./check.sh events` for CheckEvents and CheckVersions. Check the configured GraalVM toolchain, `native-image --version`, build tasks, platform and actual outputs. Inspect native resource and reflection configuration when JVM behavior differs.

| Path | Required evidence |
| --- | --- |
| Native interpreter | Run `./gradlew :relang-native:test` and exercise the resulting `relang` CLI with source and state files. |
| Standalone compiler | Run `./gradlew :relang-compiler:test`. Compile a valid source via `relangc`, run the produced executable and check rejection of invalid source. Inspect skips. |
| Embedded library | Build with `./gradlew :relang-native:stepLibrary` and follow `relang-native/README.md` for isolate and thread ownership. Load the actual shared library from a separate consumer. Exercise success, errors, repeat calls, state transfer and resource release. |

A native executable alone leaves embedding unverified. When asked to implement missing embedding support, expose a minimal interface over existing core operations. Define input encoding, buffer ownership, handle lifetime, error transport and versioning. Test validation, start, command retrieval, snapshot export and restore, single-event resume and cleanup where supported. Prevent Java exceptions from escaping the native boundary.

Use common `conformance` inputs. Compare typed results, diagnostics, exit codes where applicable and restored behavior. Capture artifact paths and commands. Report missing toolchains or targets separately from behavioral failures.
