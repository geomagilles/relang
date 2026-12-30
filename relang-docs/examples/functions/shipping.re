fn shipping(): Int {
    await timer(1s)
    5
}
fn total(subtotal: Int) = subtotal + shipping()
total(37)
// After resume: 42
