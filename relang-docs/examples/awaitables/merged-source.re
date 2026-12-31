let first = timer(1s);
let second: *Timestamp = timer(2s);
let chosen = if first.isResolved() { first } else { second };
let alarm: Awaitable<Timestamp, *Timestamp> = chosen;
// Error: RL2001
