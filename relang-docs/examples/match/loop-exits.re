fn amount(n: Int): Int {
    match n { 1 -> return 7, _ -> return 9 }
}
var sum = 0;
for n in [1, 2, 3, 4, 5] {
    match n {
        2 -> continue,
        4 -> break,
        _ -> { sum = sum + amount(n); }
    }
}
sum
// Result: 16
