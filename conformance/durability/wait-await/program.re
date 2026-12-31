fn try(n: Int): Int = n
let first = timer(0ms)
var evaluations = 0
let selected = wait (if evaluations == 0 { evaluations += 1; first } else { timer(0ms) })
let saved = selected catch return
await wait timer(0ms) catch return
let collected = await selected catch return
let direct = await first catch return
let absent: *Timestamp? = none
let missing = await absent catch return
let same = first == saved and first.id == saved.id and direct == collected
if same and missing == none and evaluations == 1 { try(42) } else { 0 }
