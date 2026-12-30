fn sumTo(n: Int): Int {
    if n <= 0 { return 0; }
    n + sumTo(n - 1)
}
sumTo(4)
// Result: 10
