let first = timer(1h)
let second = timer(1h)
let graph = first and second
let aliases = [first, second, first]
aliases.cancel()
let original = first.failure()!.meta.id
graph.cancel()
aliases.cancel()
let untouched = timer(0ms)
await untouched catch return
untouched.cancel()
let empty: [*Timestamp] = []
empty.cancel()
let missing: *Timestamp? = none
let skipped = missing?.cancel()
let reason = match first.failure()! {
    canceled: ActionCanceled -> canceled.reason.code,
    _ -> "missing"
}
original == first.failure()!.meta.id and reason == "requested" and second.hasFailed() and graph.hasFailed() and untouched.hasSucceeded() and skipped == none
