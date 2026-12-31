let alarm = timer(5s);
let alias: *Timestamp = alarm;
alarm.cancel();
match alias.failure() {
    f: ActionCanceled -> f.reason.code,
    _ -> "still waiting"
}
// Result: requested
