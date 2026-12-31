let outcome = request("stock", 1, 1, 1ms)
let alias = outcome
let source = outcome.id
let created = outcome.createdAt
let pending = not (outcome.isResolved()) and not (outcome.hasSucceeded()) and not (outcome.hasFailed())
let before = outcome.value() == none and outcome.failure() == none and outcome.resolvedAt() == none
await outcome
let failed = alias.isResolved() and alias.hasFailed() and not (alias.hasSucceeded())
let after = alias.value() == none and alias.failure() != none and alias.resolvedAt() != none
pending and before and failed and after and alias == outcome and alias.createdAt == created and alias.failure()!.meta.sourceId == source
