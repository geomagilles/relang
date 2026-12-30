fn cost(available: Bool, price: Int = if available { 7 } else { return 0 }): Int {
    price + 2
}
(cost(false) & cost(false, price: 4))
// Result: (0 & 6)
