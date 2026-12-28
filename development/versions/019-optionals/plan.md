# 019 — Lazy defaults and optional navigation

- [ ] Start from [types/optional](../../../conformance/types/optional/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Verify an absent receiver skips arguments while skipped expressions still undergo static checks. Repeat with aliases normalized in 015.
- [ ] Type and lower the absence branches, check member ranges and restore a suspended fallback without reevaluating the receiver.
- [ ] Refine stable bindings on guarded paths and join facts conservatively. Invalidate the fact on a write. Exercise a suspended guarded branch. In 045 repeat with a captured write. In 050 guard the optional winner list before indexing.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
