let alarm = timer(1s);
let pending = alarm.resolvedAt() == none;
await alarm;
pending and alarm.hasSucceeded() and alarm.resolvedAt() != none
// After resume: true
