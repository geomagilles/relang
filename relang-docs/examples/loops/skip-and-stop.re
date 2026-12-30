var sum = 0;
for n in [2, 0, 2, -1, 5] {
    if n == 0 { continue }
    if n < 0 { break }
    sum = sum + n;
}
sum
// Result: 4
