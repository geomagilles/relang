type Alarm = Awaitable<Timestamp, *Timestamp>
fn start() = timer(1s)
fn keep(alarm: Alarm): Alarm = alarm

let original = start();
let alarms = [original];
let copy = keep(alarms[0]);
let same = copy as Alarm;
let hidden: *Timestamp = same;
let key = original.id;
let created = original.createdAt;
await hidden;
hidden == original and copy.id == key and hidden.createdAt == created
// After resume: true
