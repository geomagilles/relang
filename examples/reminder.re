let alarm = timer(1s);
let reminder = alarm;
await alarm;
await reminder;
reminder.isSucceeded()
// After resume: true
