// Step script
fn double(n: Int): Int = n * 2

let work = spawn double(21)
await (work or timer(10ms))
await work
// Event: 100 start spawn(double) timer(110) wait=race(0,timer0)
// Event: 110 fire=0@110 wait=0
// Event: 111 child=0 result=42
