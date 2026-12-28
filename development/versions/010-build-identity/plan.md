# 010 — Resume the matching build

- [x] Reproduce the missing-module gap on a warm cache and the premature send in the reference host. Use an imported call as the suspended frame.
- [x] Bind the exact compiled bundle, versioned host action signatures and language identity in [RFC 004](../../decisions/004-matching-build.md). Distinguish the saved format, library ABI, deployment pins and code identity.
- [x] Check the original and selected libraries, bundle, action contract, state and outbox before effects. Refuse mismatches without changing the saved bytes. Restore the original and complete once.
- [x] Verify worker JSON and protobuf version refusal before handle decoding and provider dispatch. Reject invalid frames and impossible resolution orders in the step host.
- [x] Run the focused suites and native runner tests including patch selection, process replacement and recovery.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

The pre-release policy excludes historical binaries, cross-release migration and reverse-reader qualification.
Use relabeled current libraries only for routing tests. Exercise unsupported version tokens, corrupt bytes and restoration with the current reader.
