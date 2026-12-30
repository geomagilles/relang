fn start() = timer(1s)
fn ready(check: Bool, alarm: *Timestamp) = check and alarm.hasSucceeded()
fn finish(alarm: *Timestamp): !Timestamp = await alarm

let alarm = start()
let before = ready(true, alarm)
finish(alarm)
finish(alarm)
(before & ready(false, alarm) & ready(true, alarm))
// After resume: ((false & false) & true)
