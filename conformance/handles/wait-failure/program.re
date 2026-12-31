type Clock = Awaitable<Timestamp, *Timestamp>
fn acquire(reason: Failure): !Clock = reason
fn select(reason: Failure): !*Timestamp = wait acquire(reason) catch return
fn explicit(reason: Failure): !*Timestamp = wait acquire(reason) catch { f -> return f }
let stock = request("stock", 1, 1, 1ms)
let selected = wait stock
let original = stock.failure()!
var matches = 0
await selected catch { f -> if f.meta.id == original.meta.id { matches += 1 } }
await stock catch { f -> if f.meta.id == original.meta.id { matches += 1 } }
await wait stock catch { f -> if f.meta.id == original.meta.id { matches += 1 } }
await acquire(original) catch { f -> if f.meta.id == original.meta.id { matches += 1 } }
await select(original) catch { f -> if f.meta.id == original.meta.id { matches += 1 } }
await explicit(original) catch { f -> if f.meta.id == original.meta.id { matches += 1 } }
matches == 6 and original.meta.sourceId == stock.id and original is ActionTimedOut
