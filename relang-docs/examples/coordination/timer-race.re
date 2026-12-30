let fast = timer(1s);
let slow = timer(5s);
let race = slow or fast;
let (left & right) = race.awaitables();
await race;
right.hasSucceeded() and not (left.isResolved())
// After resume: true
