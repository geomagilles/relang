// Step script
fn double(n: Int): Int = n * 2

var count = 21
let work = spawn double(count)
count = 30
await work
// Event: 100 start spawn(double) wait=0
// Event: 101 child=0 result=42
