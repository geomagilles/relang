// Step script
fn child(x: !Int, n: Int = x catch return) = n
await spawn child(1, n: 2)
// Event: 100 start spawn(child) wait=0
// Event: 101 child=0 result=2
