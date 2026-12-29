# 065 — Verification

## 2026-12-29 · Integrated SDK

Base `7ed5772`, macOS 26.5.1 arm64, CPython 3.9.6, JDK 21 and GraalVM Community
25.6.5.1+2.1. The 789 sorted non-ignored paths and contents outside development
and specs retained digest `5635c9d3e4c6ea36eab9abb23c871071eb5da9888c0cd79cc18f6f48fe9b4ad6`.

- `./gradlew --continue verifyFast pythonNativeTest` passed in 1m20s with
  13 tasks executed and 37 reused. Core 1573, runner 391, LSP 48 and docs 75.
  JVM conformance 155/155. Both structure audits and 28 Python audit tests passed.
- Fast checked 24 SDK unit tests. Installed all 46 SDK tests in a fresh venv
  outside the checkout with Java removed from the environment. No failures or
  skips. Both examples printed 705. The wheel under `relang-python/build/dist/`
  targeted macosx_26_0_arm64 and measured 10,528,235 bytes in this run.
  The [documented compiler command](../../../relang-python/README.md#build-and-install)
  matched the 3,653-byte queued fixture byte for byte.
- Both reply orders matched the eight 064 reference responses. Core snapshots
  use deterministic map ordering and restore in a fresh process. Managed recovery
  retained the original execution and command keys and delivered three distinct
  attempts per order. A handler exited with code 86 after recording the provider
  result. A new process reconciled the exact receipt without sending again.
- Earlier checks caught Python 3.9 async mock detection, unreadable managed
  handle references and stale pre-send expiry evidence. Regression tests also
  cover timer and cancellation races with a live handler, competing isolates,
  refusal after a simulated PID change and invalid nested failures.
- Limits include local platform wheels, trusted matching libraries and the
  managed ABI 1 script restrictions from [064](../064-native-runner/verification.md).
  No package index publication, Linux native qualification or release run.
  Hosted checks, automatic review, full verification and native qualification pending.
