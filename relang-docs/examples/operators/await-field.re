type Reminder { alarm: *Timestamp }
let r = Reminder(timer(0ms));
let alarms = [r.alarm];
await r.alarm;
await alarms[0];
r.alarm.isResolved()
// After resume: true
