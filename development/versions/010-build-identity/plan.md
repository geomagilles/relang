# 010 — Resume the matching build

- [ ] Start from [CheckVersions](../../../experiments/native-runtime/tests/CheckVersions.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Bind compiled modules, linked action signatures and language semantics to codeVersion. Test old, future and corrupt state, rollback and binding retention in both loaders.
- [ ] Validate archived artifacts, binding versions, code semantics and snapshot support **before** ReferenceRunner invokes any outbox handler. Change only a signature or semantic version with identical module bytes, then remove the matching binary. Require zero calls and unchanged state in every refusal case.
- [ ] Publish a typed persisted schema and language mapping with compatibility fixtures. Separate module identity, snapshot format, runner envelope and library ABI. Allow current patch promotion only under proven equivalent semantics and supported state. Exercise old and new readers independently.
- [ ] Use archived writer bytes and binaries with known provenance against the candidate, including the reverse reader direction. Treat the current relabeled runtime fixtures as version-routing checks only. Verify refusal or explicit supported decoding, preserved evidence and rollback.
- [ ] Run `./gradlew :relang-native:runnerTest` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
