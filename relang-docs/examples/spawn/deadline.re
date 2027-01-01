// Step script
fn double(n: Int): Int = n * 2

match await spawn double(21) {
    failure: FunctionTimedOut -> failure.timeout == 10ms,
    _ -> false
}
// Event: 100 start=double@10 spawn(double)@110 wait=0
// Event: 109 tick=109 wait=0
// Event: 110 tick=110 cancel=0 result=true
