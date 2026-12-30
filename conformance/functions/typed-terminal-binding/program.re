fn fromBinding(): Bool {
    let alarm = timer(0ms);
    let n: Timestamp | Failure = await alarm;
    "$n" == "${alarm.value()}"
}
fn fromAssignment(): Bool {
    let alarm = timer(0ms);
    var n: Timestamp | Failure = now();
    n = await alarm;
    "$n" == "${alarm.value()}"
}
fromBinding() and fromAssignment()
