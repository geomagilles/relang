# 017 — Verification

## 2026-12-29 · Baseline

On macOS arm64, the installed JVM launcher from 016 rejected
`sealed type S = A | B` at 1:8 with RL1001. The base is `a85d09f`.
The declaration grammar and §4.5 are unchanged since the pin. Retain the
reserved `None` binding rule from 015. Native qualification for the batch
is scheduled on the reviewed 025 candidate at the maintainer's request.

## 2026-12-29 · Review candidate

Working tree over `a85d09f`, macOS arm64, Java 21 and GraalVM 25 on PATH.
Final input digest `eef7468c6ae95a99a0ad2b57df764c11a74a0db42b10ea69e2b5b6aefd7584e8`
(908 files outside development and specs, SHA-256 over sorted Git paths, NUL and
raw SHA-256 of contents, including nonignored new files and symlink targets).

- `./gradlew --continue :relang-runner:test --tests '*.ModuleLauncherTest.restoresTheQualifiedVariantBehindAnImportedConstructorAlias' :relang-core:test --tests '*.ModuleLinkerTest' --tests '*.SealedVariantTypeTest'`
  passed. Both codecs returned `left.B { n: 42 }` from a new JVM. GoldenRecoveryTest
  also checks one send, effect and acknowledgment per invocation. SealedVariantTest
  rejects foreign tags, forged locals and handles hidden in inactive alternatives.
- `./gradlew --continue :relang-lsp:test testVSCodeHost :relang-intellij:test verifyFast`
  passed verifyFast and IntelliJ. Only the additional testVSCodeHost failed on a
  relative link in the extension README. Replaced that link with a runnable example
  during the run, the only change since digest `3c55eba46d4af9b14001cf705a2b95560b1bc19c64197fe70df8d11b5e460e31`.
  The example returned `decisions.Declined { reason: no }`. Reran
  `npm run test:host` in relang-vscode. Unpacked and installed extensions passed.
- 1,842 core, 524 runner, 55 LSP, 21 IntelliJ and 108 documentation tests passed
  without skips (build/test-results/test in each module). All 182 JVM cases and
  13 adapter checks passed. Includes six new cases for missing, repeated and open
  declarations, both constructors and two restarts.
- Early LSP integration failures exposed response serialization, an invalid diagnostic
  fixture and completion on incomplete references. Reviewed fixes cover referenced
  expressions, aliases, namespace shadowing, UTF-16 offsets and a real imported
  `_cursor` variant. IntelliJ uses TextMate locally. LSP completion was tested
  over the protocol and VS Code.
- Full verifyAll pending review. Native compiler, interpreter, reference runner
  and installed Python checks are registered for the end of the batch.
