let a = dispatch("echo", 21)
let b = dispatch("echo", 22)
let values = await [a, a, b]
let first: Int = values[0] catch return
let second: Int = values[1] catch return
let failed = match values[2] { f: ActionFailed -> f.meta.sourceId == b.id, _ -> false }
if failed and first == 21 and second == first { first + second } else { 0 }
