# Verification on 2026-12-27

Reviewed plan `726de8e9543c82443cf64220f3b7bc29e26ad90c` with local planning and skill
corrections for PR #34. Design pin `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`.
The original implementation evidence remains in [000](../../versions/000-baseline/verification.md).
The specification fingerprint for this checkout was
`253982523b2e9f454247c1dbff2b997656930f9b2ac2ad664716690b86cc39fd`.
The checkout and design pin intentionally have different specification trees.

## Observed checks

- Ran `python3 -B .claude/skills/roadmap-audit/scripts/check.py` from the root.
  All 61 tracker rows, including 000, passed the structural checks.
- Ran `python3 -B -m unittest discover -s .claude/skills/roadmap-audit/scripts`.
  Eight tests passed, including a cycle, unknown dependencies, duplicate IDs, disputed
  completion, conflicting pins and a dated placeholder followed by other text.
  The read-only control compared all fixture bytes before and after the check.
- Ran the skill creator’s `quick_validate.py` on the new skill and
  `python3 -B .claude/skills/skill-audit/scripts/check.py` on the shared skills.
  Validation passed with PyYAML 6.0.5. All three existing skill-audit unit tests passed.
- Compared the complete tracker with every scope, work plan and verification file.
  A separate Python inspection checked Markdown tables, local links, pinned Git objects and
  headings, the 70 ADR references, 16 CSV IDs, source inventories and scenario assignments.
  Decision rows 1–62 and golden lines 23–77 each have one primary assignment.
  Explicit follow-up cases appear in the assertion column. These references do not
  count as successful executions.
- Simulated selection with ordinary and reversed priority among ready rows, assuming each
  selected feature passes. Both reached 56 new increments including 059. With the three
  external decisions withheld, exactly 056, 057, 058 and 060 remained. With decisions
  available, 060 transitively requires all 59 preceding features plus 000.
- Checked that the historical 000 row, selection rules, current-functionality matrix,
  language inventory, changelog, 000 directory and specification paths were preserved.

## Baseline probes

Used the existing local JVM distribution and native interpreter on macOS, with GraalVM
CE 25.0.1 for the JVM. Each program ran in a separate process from a disposable directory.
The two commands were `relang-core/build/install/relang-core/bin/relang-core probe.re` and
`relang-native/build/native/nativeCompile/relang probe.re`, using absolute executable paths.
Both hosts agreed on the following 19 inputs, for 38 checked observations. Results are
printed payloads or diagnostic codes. Binary provenance was not requalified by a clean build.

| 000 source | Observed on both |
| --- | --- |
| `let m = 7; 1m` | 7 |
| `let m = 7; 1; m` | 7 |
| `let m = 7; 1` then `m` on the next line | 7 |
| `let m = 7; 1__0m` | 7 |
| `1__0` | 10 |
| `1__0m` | RL2002 |
| `0min` | 0h |
| `1min` | 1min |
| `10min` | 10min |
| `153722867280912min` | 153722867280912min |
| `153722867280913min` | RL2021 |
| `let x = 1; "$x"` | Literal $x |
| `fn f(x) = x; f(3)` | RL2005 |
| `fn f(a: Int = 1, b: Int): Int = a + b; f(b: 2)` | RL2020 |
| `fn f(): Int { true } f()` | true |
| `fn f() { let x = 7 } f()` | 7 |
| `for x in [1,2] { x }` | RL1001 |
| `let x: Int? = none; x != none` | RL2006 |
| `let x = 1; x = 2; x` | 2 |

## Independent challenge and limits

Eight specialist reviews were followed by five fresh reviews covering language migration,
runtime traces, the corrected dependency sequence, the audit helper and tooling, and
assignment of the pinned scenarios. Follow-up findings moved the closure migration
review to 012, separated typed execution from parse controls in 027, distinguished
sent and unsent cancellation, required 038 for uncertain sends in map and split the
local-accumulator controls between 051 and 052. Rechecked the affected plans and graph.

The seven workflow walkthroughs are design simulations. No full Gradle verification,
runtime rebuild, IDE installation, external provider call or new language feature was
part of this audit. No status advanced. The three unresolved questions still require
a decision before the corresponding restrictions can be removed.
