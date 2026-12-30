fn subtotal(price: Int, count: Int): Int = price * count
fn charge(count: Int): Int {
    if count == 0 { return 0; }
    subtotal(7, count: count) + 2
}
(charge(0) & charge(3))
// Result: (0 & 23)
