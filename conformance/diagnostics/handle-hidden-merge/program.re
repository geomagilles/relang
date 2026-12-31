let visible = timer(1ms)
var hidden: *Timestamp = visible
hidden = timer(2ms)
let chosen = if visible.isResolved() { visible } else { hidden }
let task: Awaitable<Timestamp, *Timestamp> = chosen
