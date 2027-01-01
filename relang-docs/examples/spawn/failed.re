// Step script
fn stop(): Timestamp | Failure {
    let alarm = timer(1h)
    alarm.cancel()
    await alarm
}

match await spawn stop() {
    report: FunctionFailed -> match report.cause {
        failure: ActionCanceled -> "timer canceled",
        _ -> "other failure"
    },
    _ -> "unexpected"
}
// Event: 100 start spawn(stop) wait=0
// Event: 101 child=0 result=timer canceled
