let fast = timer(1s);
let slow = timer(5s);
let race = fast or slow;
await race;
let stillWaiting = not (slow.isResolved());
race.cancel();
stillWaiting and slow.hasFailed() and race.hasSucceeded()
// After resume: true
