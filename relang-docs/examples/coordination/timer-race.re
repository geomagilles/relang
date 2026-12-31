let fast = timer(1s);
let slow = timer(5s);
let race = slow or fast;
let hidden: *Timestamp = race;
let winner = wait race catch return;
let fired = await hidden catch return;
winner == fast and fired == (await fast catch return) and not (slow.isResolved())
// After resume: true
