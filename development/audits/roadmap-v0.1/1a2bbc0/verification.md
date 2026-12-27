# Verification on 2026-12-27

Reviewed the planning update to `c032ac410a7ea96838cc21564aebb12b250ece63`
against `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`. The [previous audit](../verification.md)
records the earlier evidence. The target changed in 23 specification files and
the reference grammar test. No production code change is implied by these edits.

## Roadmap verification

- Ran `python3 -B .claude/skills/roadmap-audit/scripts/check.py` and the unit tests
  for roadmap-audit and skill-audit. The tracker and all 11 tests passed. The new
  skill also passed the repository structure check and quick validation.
- A separate read-only inspection resolved roadmap links against Git objects. Checked
  tables, anchors, dependencies, scope pins and titles, test commands, links to the
  shared completion checks, and all 60 pending verification records. The historical
  baseline, language inventory, current compliance matrix and earlier audit are intact.
- Simulated the first and last eligible choices independently, assuming success.
  Both reached 56 new features. Only 056–058 and 060 remained. With those decisions
  resolved, 060 transitively requires all 60 predecessors. Neither simulation changes
  delivery status. Rechecked the seven walkthroughs and first failure per increment.
- Compared the 60-file inventory with the pin. Matched all 73 validated ADR IDs
  and 16 governance IDs, the 41 canonical section references, 68 named grammar
  rules including lexical fragments and all nine failure invariants. Reviewed the
  normative text in full. Read guides, individual decisions and historical tickets
  selectively. Coverage assignments measure planned checks, not semantic completeness.
- Compared all 62 earlier decision examples by full row text. Only new rows 28, 29,
  32, 33 and 34 were inserted. Checked all 67 data rows and golden lines 23–77 for
  exactly one primary owner each. Old decision 50 is now 55. Together with golden
  line 37 it moves from 055 to 053. The other existing owners are unchanged.
- The checkout fingerprint is
  `253982523b2e9f454247c1dbff2b997656930f9b2ac2ad664716690b86cc39fd`.
  It identifies the older local specification tree, separate from the planning pin.
  The review uses committed inputs from the remote target directly.

## Reference grammar in isolation

Generated the pinned ReLangV01 parser under a temporary directory with ANTLR 4.13.2.
Used Java 25 to compile it and a copy of the
[pinned test class](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/relang-core/src/test/java/com/relang/spec/SpecificationGrammarTest.java).
Only the Markdown input path changed in that copy. Read the grammar, test and top-level
Markdown files from the same commit using `git show`. Invoked the 17 test methods
and all 440 generated examples directly. All passed.

Additional calls to the program entry verified the following distinctions.

| Context | Observed result |
| --- | --- |
| `fn f(__0m: Int): Int { 1__0m }` | Two statements, the number 1 then the identifier `__0m`. A space between them makes no difference. |
| `fn f(m: Int): Int { 1m }` | One statement with one duration token. Type checking is separate. |
| Bound residual names in blocks ending in `1__0` or `1e` | Two statements in each block. |
| Single expression after `fn f() =` | All of `1__0m`, `1__0`, `1e`, `1 & 2`, `getPair(1 & 2)` and `[1,]` produce parser errors. |
| Same context with `(1 & 2)`, `getPair((1 & 2))` or `true == 1 < 2` | Each parses. |
| Bodies containing `Point { x }`, `42e0` or `42 == 42.0` | Each parses. The checker must reject a lambda applied to a record and a direct mixed numeric comparison. |

## Current behavior on two local hosts

On 2026-12-27 the existing macOS JVM distribution (GraalVM CE 25.0.1) and native
interpreter agreed on these 41 inputs. Each ran in a separate process with a
disposable `probe.re` outside the worktree. The commands used absolute paths to
`relang-core/build/install/relang-core/bin/relang-core probe.re` and
`relang-native/build/native/nativeCompile/relang probe.re`. Compare the printed
result or the first diagnostic code. Display alone does not establish a stored type.

| Source in the current dialect | Observation on each host |
| --- | --- |
| `42e0` | `42.0` |
| `let as = 3; as` | `3` |
| `42 as Float` | `RL2002` |
| `let x: Float = 42; x` | `42` |
| `let x: Int = 42.0; x` | `RL2001` |
| `fn scale(x: Float): Float = x; scale(42)` | `42` |
| `fn scale(x: Float): Float = x; scale(x: 42)` | `42` |
| `let x = 1.0; x = 2; x` | `2` |
| `7 / 2.0` | `3.5` |
| `5.0 / 2` | `2.5` |
| `42 == 42.0` | `true` |
| `9007199254740993 > 9007199254740992.0` | `false` |
| `type P { x: Int } P { x: 7 }.x` | `7` |
| `type P { x: Int } P(x: 7).x` | `RL2004` |
| `type P { x: Int } let x = 7; P { x }.x` | `RL1001` |
| `fn pick(a: Int, s: String, b: Int): Int = a; pick(1, "x", 2)` | `1` |
| `fn f(x: Int?): Int = 1; f()` | `RL2003` |
| `type Point { x: Int, y: Int } Point(1, 2).x` | `RL2004` |
| `let a: [Float] = [1]; a` | `[1]` |
| `let p = 2; 3 as p` | `RL2002` |
| `1__0` | `10` |
| `7 / 2` | `3` |
| `7.0 / 2.0` | `3.5` |
| `fn f() = g() fn g() = 42 fn h(): Float = f() h()` | `42` |
| `fn g() = 42 fn f() = g() fn h(): Float = f() h()` | `42` |
| `fn f() = g() fn g() = true fn h(): Int = f() h()` | `true` |
| `fn g() = true fn f() = g() fn h(): Int = f() h()` | `RL2001` |
| `let __0m = 7; 1__0m` | `RL2002` |
| `let e = 7; 1e` | `7` |
| `let __0 = 7; 1__0` | `10` |
| `let p = 1 & 2; p` | `(1 & 2)` |
| `[1,]` | `[1]` |
| `true == 1 < 2` | `RL2006` |
| `"${1@}"` | `1` |
| `let m = 7; 1__0m` | `7` |
| `let m = 7; let __0m = 8; (1__0m)` | `RL1001` |
| `let e = 7; (1e)` | `RL1001` |
| `let m = 7; let __0m = 8; fn invalid() = 1__0m` | `7` |
| `let e = 7; fn f() = 1e` | `7` |
| `let n: Int = none; n` | Exit 0, no printed result |
| `fn bad(): Int { true } bad()` | `true` |

The comparison above the exact integer range of binary64 demonstrates why both
explicit calculations must be tested. The numeric result printed for a Float slot
does not establish that the current host delivered a converted value. Inspect the
actual operand tags at the call and after restoration.

These are observations of existing binaries. No clean rebuild, full Gradle suite,
packaged host installation, live provider, or execution of proposed v0.1 features
was part of this review. The workflow traces are simulations. No status advanced.
