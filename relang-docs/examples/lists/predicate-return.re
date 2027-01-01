fn firstNegative(values: [Int]): Int {
    values.any {
        if it < 0 { return it }
        false
    }
    0
}
firstNegative([5, -2, -3])
// Result: -2
