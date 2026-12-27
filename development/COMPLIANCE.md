# Compliance

## Current functionality

**Unverified.** No baseline measurements exist yet. Use one row per [behavior](LANGUAGE.md) and link
results to the tested revision, cases and commands in the increment's verification record.

| Behavior | Parse and type check | JVM | Persistence | Native library | JVM CLI | Native interpreter | Compiled | Runner | LSP | TextMate | VS Code | IntelliJ | Docs | Tests | Evidence |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |

Use PASS, FAIL, PARTIAL, BLOCKED, UNVERIFIED or N/A. Explain exclusions. Preserve failures and distinguish
missing evidence from observed defects. A successful build alone cannot establish functional coverage.

## Target coverage

**Unmeasured.** The requirement inventory and denominator are unknown.

| Requirement ID | Source section and specification revision | Behavior IDs | Increment | Coverage | Gap or evidence |
| --- | --- | --- | --- | --- | --- |

Track each applicable target requirement once as Unassessed, Planned, Partial or Verified. Count only
Verified requirements toward coverage, and only publish a ratio for a defined, versioned denominator.
Link external governance IDs where useful. Their historical statuses remain independent of current results.
Record changed, removed and conflicting requirements with their impact on future increments.
