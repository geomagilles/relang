fn increment(n: Int?): Int {
    if none == n { return 0 }
    n + 1
}
(increment(41) & increment(none))
// Result: (42 & 0)
