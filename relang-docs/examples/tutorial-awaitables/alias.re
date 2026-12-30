let alarm = timer(5s);
let alias = alarm;
let waiting = not (alarm.isResolved()) and alarm.value() == none;
await alarm;
await alias;
waiting and alias.isResolved() and alias.hasSucceeded() and alias.value() != none
// After resume: true
