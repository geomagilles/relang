let alarm = timer(1s);
let reminder = alarm;
await alarm;
await reminder;
reminder.hasSucceeded()
// After resume: true
