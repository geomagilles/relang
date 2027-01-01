// Step script
fn double(n: Int): Int = n * 2

await spawn double(21)
// Event: 100 start=double@10 spawn(double)@110 wait=0
// Event: 110 child=0 result=42
