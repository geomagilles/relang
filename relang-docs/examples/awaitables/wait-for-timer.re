fn start(): *Timestamp = timer(1s)
fn finish(alarm: *Timestamp): !Timestamp = await alarm
let alarm = start();
let result = finish(alarm);
result is Timestamp
// After resume: true
