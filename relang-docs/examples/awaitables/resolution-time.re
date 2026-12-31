let alarm = timer(1s);
let pending = alarm.resolvedAt() == none;
let earlier = alarm.isResolved();
await alarm;
pending and not earlier and alarm.isResolved()
    and alarm.hasSucceeded() and not alarm.hasFailed()
    and alarm.resolvedAt() != none and alarm.value() != none
    and alarm.failure() == none
// After resume: true
