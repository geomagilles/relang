type Reminder { alarm: *Timestamp }
let r = Reminder(timer(0ms));
await r.alarm
// Error: RL2008
