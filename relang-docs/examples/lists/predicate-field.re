type Rule { filter: Bool }
fn overrides(rule: Rule): Map<String, Int> {
    if (rule.filter) { return { "limit": 1 } }
    {}
}
let enabled = overrides(Rule(true))
let disabled = overrides(Rule(false))
(enabled["limit"] ?? 0) + (disabled["limit"] ?? 0)
// Result: 1
