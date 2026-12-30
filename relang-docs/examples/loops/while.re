var n = 0;
var total = 0;
while n < 5 {
    n = n + 1;
    if n == 2 { continue; }
    if n == 4 { break; }
    total = total + n;
}
total
// Result: 4
