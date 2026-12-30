type Reminder { alarm: *Timestamp }
let r = Reminder(timer(0ms));
let alarms = [r.alarm];
await (r.alarm);
await (alarms[0]);
let n = 2;
not (n > 2)
// After resume: true
