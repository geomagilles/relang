# 017 — Closed variant declarations

- [ ] Start from [UserTypeTest](../../../relang-core/src/test/java/com/relang/types/UserTypeTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve family membership over the module graph and test variant lookup, completion and codecs across import boundaries.
- [ ] Run `./gradlew :relang-core:test --tests '*.UserTypeTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Integration cases

- Migrate the open family examples in UserTypeTest, ScalarTypeTest, TypeAlgebraTest,
  ModuleLinkerTest, ModuleSourceTest, RecordConstructionTypeTest, RecordConstructionTest,
  DurableWorkerTest, types/required-family, types/optional-family and the syntax reference.
- Validate a nonempty member list against local record declarations in both orders.
  Cover aliases, missing and additional records, duplicates, privacy, imports and extension.
  Check source spans, LSP and installed VS Code completion, and IntelliJ token scopes.
- Compare types/sealed-variants and durability/sealed-variants on the installed launcher.
  Check the second variant survives one timer and the module case resolves an imported alias.
  Register the same cases for standalone compilation and the reference host at 025.
- Run verifyFast before review and verifyAll before merge. Defer exhaustiveness to 018.
