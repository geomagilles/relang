# 019 — Lazy defaults and optional navigation

- [x] Start from [types/optional](../../../conformance/types/optional/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Verify an absent receiver skips arguments while skipped expressions still undergo static checks. Repeat with aliases normalized in 015.
- [x] Type and lower the absence branches, check member ranges and restore a suspended fallback without reevaluating the receiver.
- [x] Refine stable bindings on guarded paths and join facts conservatively. Invalidate the fact on a write. Exercise a suspended guarded branch. In 045 repeat with a captured write. In 050 guard the optional winner list before indexing.
- [x] Run `./gradlew conformanceJvm` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration cases

- Check chaining through optional fields, right grouping, present zero and false,
  optional defaults and guards in both operand orders. Exercise both outcomes
  and a write on the selected path. Keep the low-precedence await change in 027.
- Compare skipped and evaluated waits with fresh-process recovery. Check member
  locations in the CLI and editors. The maintainer deferred native execution to
  [025](../025-transfer-boundary/plan.md). Index and map navigation follow in 020 and 021.
