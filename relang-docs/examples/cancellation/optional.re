fn stop(alarm: *Timestamp?): Unit? = alarm?.cancel()
let reminder = timer(1s);
let absent = stop(none);
stop(reminder);
absent == none and reminder.hasFailed()
// Result: true
