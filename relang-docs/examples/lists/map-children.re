// Step script
fn double(n: Int): Int = n * 2
let values = [1, 2].map { await spawn double(it) catch return }
values[0] + values[1]
// Event: 100 start spawn(double) wait=0
// Event: 101 child=0 spawn(double) wait=1
// Event: 102 child=1 result=6
