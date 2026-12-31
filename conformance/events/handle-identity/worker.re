let first = request("echo", 20, 1, 10s)
let other = request("echo", 22, 1, 10s)
let alias = first
let id = first.id
let created = first.createdAt
let pending = not (alias.isResolved()) and alias.resolvedAt() == none and alias.failure() == none
let before: Int? = alias.value()
let a: Int = await first catch return
let b: Int = await other catch return
let saved = before == none and alias == first and alias != other
let metadata = id == alias.id and created == alias.createdAt and id != other.id
let observed = alias.hasSucceeded() and not (alias.hasFailed()) and alias.resolvedAt() != none
let current: Int? = alias.value()
if pending and saved and metadata and observed and current! == a { a + b } else { 0 }
