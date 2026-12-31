type Alarm = Awaitable<Timestamp, *Timestamp>
fn acquire(reason: Failure): !Alarm = reason
fn run(reason: Failure): !Timestamp {
    let alarm = wait acquire(reason) catch return
    await alarm
}
let stock = request("stock", 1, 1, 5s)
await stock
let original = stock.failure()!
match run(original) {
    f: Failure -> f.meta.id == original.meta.id,
    _ -> false
}
// After resume: true
